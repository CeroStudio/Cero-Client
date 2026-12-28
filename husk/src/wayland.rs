//! Pictures with transparency for Wayland, in memory shared with the compositor.

use crate::paint::Area;
use memmap2::MmapMut;
use std::fs::{File, OpenOptions};
use std::os::fd::AsFd;
use std::os::unix::fs::OpenOptionsExt;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::Arc;
use wayland_client::backend::{Backend, ObjectId};
use wayland_client::globals::{registry_queue_init, GlobalListContents};
use wayland_client::protocol::{wl_buffer, wl_registry, wl_shm, wl_shm_pool, wl_surface};
use wayland_client::{delegate_noop, Connection, Dispatch, EventQueue, Proxy, QueueHandle};
use wayland_protocols::xdg::activation::v1::client::xdg_activation_v1;
use winit::raw_window_handle::{HasDisplayHandle, HasWindowHandle, RawDisplayHandle, RawWindowHandle};
use winit::window::Window;

const MAX_BUFFERS: usize = 3;

struct State;

pub struct Buffer {
    pub buffer: wl_buffer::WlBuffer,
    pixels: MmapMut,
    /// The compositor reads it.
    pub used: Arc<AtomicBool>,
    age: usize,
}

impl Buffer {
    pub fn new<S>(shm: &wl_shm::WlShm, handle: &QueueHandle<S>, (width, height): (i32, i32)) -> Result<Buffer, String>
    where
        S: Dispatch<wl_shm_pool::WlShmPool, ()> + Dispatch<wl_buffer::WlBuffer, Arc<AtomicBool>> + 'static,
    {
        let bytes = width as usize * height as usize * 4;
        let size = i32::try_from(bytes).map_err(|e| e.to_string())?;
        let file = shared_file(bytes as u64).map_err(|e| e.to_string())?;
        // Nobody else can open the file, and its size does not change.
        let pixels = unsafe { MmapMut::map_mut(&file) }.map_err(|e| e.to_string())?;
        let used = Arc::new(AtomicBool::new(false));
        let pool = shm.create_pool(file.as_fd(), size, handle, ());
        let buffer = pool.create_buffer(0, width, height, width * 4, wl_shm::Format::Argb8888, handle, used.clone());
        pool.destroy();
        Ok(Buffer { buffer, pixels, used, age: 0 })
    }

    pub fn pixels(&mut self) -> &mut [u32] {
        // A page of memory is always aligned for the pixels.
        unsafe { std::slice::from_raw_parts_mut(self.pixels.as_mut_ptr().cast::<u32>(), self.pixels.len() / 4) }
    }
}

impl Drop for Buffer {
    fn drop(&mut self) {
        self.buffer.destroy();
    }
}

pub struct Output {
    buffers: Vec<Buffer>,
    size: (i32, i32),
    shm: wl_shm::WlShm,
    surface: wl_surface::WlSurface,
    queue: EventQueue<State>,
    connection: Connection,
}

/// A file without name, only for this program and the compositor.
fn shared_file(size: u64) -> std::io::Result<File> {
    static COUNT: AtomicU32 = AtomicU32::new(0);
    let folder = std::env::var_os("XDG_RUNTIME_DIR").map_or_else(std::env::temp_dir, PathBuf::from);
    let path = folder.join(format!("husk-{}-{}", std::process::id(), COUNT.fetch_add(1, Ordering::Relaxed)));
    let file = OpenOptions::new().read(true).write(true).create_new(true).mode(0o600).open(&path)?;
    std::fs::remove_file(&path)?;
    file.set_len(size)?;
    Ok(file)
}

/// The connection of winit and the surface of the window. None if it is not a Wayland window.
fn surface_of(window: &Window) -> Result<Option<(Connection, wl_surface::WlSurface)>, String> {
    let display = window.display_handle().map_err(|e| e.to_string())?.as_raw();
    let handle = window.window_handle().map_err(|e| e.to_string())?.as_raw();
    let (RawDisplayHandle::Wayland(display), RawWindowHandle::Wayland(handle)) = (display, handle) else { return Ok(None) };
    // The connection and the surface belong to winit, and live longer than this output.
    let backend = unsafe { Backend::from_foreign_display(display.display.as_ptr().cast()) };
    let connection = Connection::from_backend(backend);
    let id = unsafe { ObjectId::from_ptr(wl_surface::WlSurface::interface(), handle.surface.as_ptr().cast()) }.map_err(|e| e.to_string())?;
    let surface = wl_surface::WlSurface::from_id(&connection, id).map_err(|e| e.to_string())?;
    Ok(Some((connection, surface)))
}

/// Puts the window above the others: the compositor only accepts it after a click, that the token proves.
pub fn activate(window: &Window, token: &str) -> Result<(), String> {
    let Some((connection, surface)) = surface_of(window)? else { return Ok(()) };
    let (globals, queue) = registry_queue_init::<State>(&connection).map_err(|e| e.to_string())?;
    let activation: xdg_activation_v1::XdgActivationV1 = globals.bind(&queue.handle(), 1..=1, ()).map_err(|e| e.to_string())?;
    activation.activate(token.into(), &surface);
    activation.destroy();
    connection.flush().map_err(|e| e.to_string())
}

impl Output {
    /// None if the window is not a Wayland window.
    pub fn new(window: &Window) -> Result<Option<Output>, String> {
        let Some((connection, surface)) = surface_of(window)? else { return Ok(None) };
        let (globals, queue) = registry_queue_init::<State>(&connection).map_err(|e| e.to_string())?;
        let shm = globals.bind(&queue.handle(), 1..=1, ()).map_err(|e| e.to_string())?;
        Ok(Some(Output { buffers: vec![], size: (0, 0), shm, surface, queue, connection }))
    }

    fn free_buffer(&mut self) -> Result<usize, String> {
        self.queue.dispatch_pending(&mut State).map_err(|e| e.to_string())?;
        loop {
            if let Some(free) = self.buffers.iter().position(|buffer| !buffer.used.load(Ordering::Acquire)) {
                return Ok(free);
            }
            if self.buffers.len() < MAX_BUFFERS {
                self.buffers.push(Buffer::new(&self.shm, &self.queue.handle(), self.size)?);
            } else {
                self.queue.blocking_dispatch(&mut State).map_err(|e| e.to_string())?;
            }
        }
    }

    pub fn present(&mut self, width: i32, height: i32, area: Area, draw: impl FnOnce(&mut [u32], usize)) -> Result<(), String> {
        if self.size != (width, height) {
            self.buffers.clear();
            self.size = (width, height);
        }
        let index = self.free_buffer()?;
        let buffer = &mut self.buffers[index];
        let age = buffer.age;
        draw(buffer.pixels(), age);
        buffer.used.store(true, Ordering::Release);
        self.surface.attach(Some(&buffer.buffer), 0, 0);
        if self.surface.version() >= 4 {
            self.surface.damage_buffer(area.x0, area.y0, area.width(), area.height());
        } else {
            self.surface.damage(0, 0, i32::MAX, i32::MAX);
        }
        self.surface.commit();
        for buffer in self.buffers.iter_mut().filter(|buffer| buffer.age > 0) {
            buffer.age += 1;
        }
        self.buffers[index].age = 1;
        self.connection.flush().map_err(|e| e.to_string())
    }
}

impl Dispatch<wl_registry::WlRegistry, GlobalListContents> for State {
    fn event(_: &mut State, _: &wl_registry::WlRegistry, _: wl_registry::Event, _: &GlobalListContents, _: &Connection, _: &QueueHandle<State>) {}
}

delegate_noop!(State: ignore wl_shm::WlShm);
delegate_noop!(State: ignore wl_shm_pool::WlShmPool);
delegate_noop!(State: ignore xdg_activation_v1::XdgActivationV1);

impl Dispatch<wl_buffer::WlBuffer, Arc<AtomicBool>> for State {
    fn event(_: &mut State, _: &wl_buffer::WlBuffer, event: wl_buffer::Event, used: &Arc<AtomicBool>, _: &Connection, _: &QueueHandle<State>) {
        if let wl_buffer::Event::Release = event {
            used.store(false, Ordering::Release);
        }
    }
}
