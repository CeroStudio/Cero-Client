//! Popup of Wayland, in the layer above the windows. winit does not have it: it has its own connection.

use crate::popup::{copy_pixels, Event, Sender, Surface, MARGIN};
use crate::wayland::Buffer;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use wayland_client::globals::{registry_queue_init, GlobalListContents};
use wayland_client::protocol::{wl_buffer, wl_callback, wl_compositor, wl_pointer, wl_registry, wl_seat, wl_shm, wl_shm_pool, wl_surface};
use wayland_client::{delegate_noop, Connection, Dispatch, QueueHandle, WEnum};
use wayland_protocols::wp::cursor_shape::v1::client::{wp_cursor_shape_device_v1 as cursor_device, wp_cursor_shape_manager_v1 as cursor_manager};
use wayland_protocols::wp::fractional_scale::v1::client::{wp_fractional_scale_manager_v1, wp_fractional_scale_v1};
use wayland_protocols::wp::viewporter::client::{wp_viewport, wp_viewporter};
use wayland_protocols::xdg::activation::v1::client::{xdg_activation_token_v1, xdg_activation_v1};
use wayland_protocols_wlr::layer_shell::v1::client::{zwlr_layer_shell_v1, zwlr_layer_surface_v1};

const LEFT_BUTTON: u32 = 0x110;
/// The scales of the compositor are in parts of this number.
const SCALE_PARTS: f32 = 120.0;

/// Receives the events, in a thread.
struct State {
    sender: Sender,
    surface: wl_surface::WlSurface,
    seat: Option<wl_seat::WlSeat>,
    pointer: Option<wl_pointer::WlPointer>,
    cursors: Option<cursor_manager::WpCursorShapeManagerV1>,
    cursor: Option<cursor_device::WpCursorShapeDeviceV1>,
    activation: Option<xdg_activation_v1::XdgActivationV1>,
    scale: f32,
    closed: bool,
}

pub struct Layer {
    connection: Connection,
    handle: QueueHandle<State>,
    shm: wl_shm::WlShm,
    surface: wl_surface::WlSurface,
    layer: zwlr_layer_surface_v1::ZwlrLayerSurfaceV1,
    /// Without them, the scale is always 1.
    viewport: Option<wp_viewport::WpViewport>,
    fraction: Option<wp_fractional_scale_v1::WpFractionalScaleV1>,
    buffers: Vec<Buffer>,
    /// Without the scale. Given with a picture: KWin would think that the surface already has it.
    size: (i32, i32),
}

impl Layer {
    pub fn open(sender: Sender) -> Result<Layer, String> {
        let connection = Connection::connect_to_env().map_err(|e| e.to_string())?;
        let (globals, mut queue) = registry_queue_init::<State>(&connection).map_err(|e| e.to_string())?;
        let handle = queue.handle();
        let shell: zwlr_layer_shell_v1::ZwlrLayerShellV1 = globals.bind(&handle, 1..=4, ()).map_err(|e| e.to_string())?;
        let compositor: wl_compositor::WlCompositor = globals.bind(&handle, 3..=6, ()).map_err(|e| e.to_string())?;
        let shm = globals.bind(&handle, 1..=1, ()).map_err(|e| e.to_string())?;
        let surface = compositor.create_surface(&handle, ());
        let layer = shell.get_layer_surface(&surface, None, zwlr_layer_shell_v1::Layer::Overlay, "notification".into(), &handle, ());
        layer.set_anchor(zwlr_layer_surface_v1::Anchor::Bottom | zwlr_layer_surface_v1::Anchor::Right);
        layer.set_margin(0, MARGIN as i32, MARGIN as i32, 0);
        layer.set_keyboard_interactivity(zwlr_layer_surface_v1::KeyboardInteractivity::None);
        let scales = globals.bind::<wp_fractional_scale_manager_v1::WpFractionalScaleManagerV1, _, _>(&handle, 1..=1, ());
        let viewporter = globals.bind::<wp_viewporter::WpViewporter, _, _>(&handle, 1..=1, ());
        let (viewport, fraction) = match (viewporter, scales) {
            (Ok(viewporter), Ok(scales)) => {
                (Some(viewporter.get_viewport(&surface, &handle, ())), Some(scales.get_fractional_scale(&surface, &handle, ())))
            }
            _ => (None, None),
        };
        let mut state = State {
            sender,
            surface: surface.clone(),
            seat: globals.bind(&handle, 1..=5, ()).ok(),
            pointer: None,
            cursors: globals.bind(&handle, 1..=1, ()).ok(),
            cursor: None,
            activation: globals.bind(&handle, 1..=1, ()).ok(),
            scale: 1.0,
            closed: false,
        };
        std::thread::spawn(move || {
            while !state.closed {
                if queue.blocking_dispatch(&mut state).is_err() {
                    state.sender.send(Event::Closed);
                    break;
                }
            }
        });
        Ok(Layer { connection, handle, shm, surface, layer, viewport, fraction, buffers: vec![], size: (0, 0) })
    }
}

impl Surface for Layer {
    fn resize(&mut self, width: f32, height: f32, _: f32) -> bool {
        self.layer.set_size(width as u32, height as u32);
        self.size = (width as i32, height as i32);
        self.surface.commit();
        let _ = self.connection.flush();
        self.buffers.clear();
        false
    }

    fn present(&mut self, width: u32, height: u32, pixels: &[u8]) -> Result<(), String> {
        let free = self.buffers.iter().position(|buffer| !buffer.used.load(Ordering::Acquire));
        let index = match free {
            Some(index) => index,
            None => {
                self.buffers.push(Buffer::new(&self.shm, &self.handle, (width as i32, height as i32))?);
                self.buffers.len() - 1
            }
        };
        let buffer = &mut self.buffers[index];
        copy_pixels(pixels, buffer.pixels());
        buffer.used.store(true, Ordering::Release);
        if let Some(viewport) = &self.viewport {
            viewport.set_destination(self.size.0, self.size.1);
        }
        self.surface.attach(Some(&buffer.buffer), 0, 0);
        self.surface.damage(0, 0, i32::MAX, i32::MAX);
        self.surface.commit();
        self.connection.flush().map_err(|e| e.to_string())
    }
}

impl Drop for Layer {
    fn drop(&mut self) {
        if let Some(fraction) = &self.fraction {
            fraction.destroy();
        }
        if let Some(viewport) = &self.viewport {
            viewport.destroy();
        }
        self.layer.destroy();
        self.surface.destroy();
        // The answer ends the thread.
        self.connection.display().sync(&self.handle, ());
        let _ = self.connection.flush();
    }
}

impl Dispatch<wl_callback::WlCallback, ()> for State {
    fn event(state: &mut State, _: &wl_callback::WlCallback, _: wl_callback::Event, _: &(), _: &Connection, _: &QueueHandle<State>) {
        state.closed = true;
    }
}

impl Dispatch<zwlr_layer_surface_v1::ZwlrLayerSurfaceV1, ()> for State {
    fn event(state: &mut State, layer: &zwlr_layer_surface_v1::ZwlrLayerSurfaceV1, event: zwlr_layer_surface_v1::Event, _: &(), _: &Connection, _: &QueueHandle<State>) {
        match event {
            zwlr_layer_surface_v1::Event::Configure { serial, .. } => {
                layer.ack_configure(serial);
                state.sender.send(Event::Ready);
            }
            zwlr_layer_surface_v1::Event::Closed => state.sender.send(Event::Closed),
            _ => {}
        }
    }
}

impl Dispatch<wp_fractional_scale_v1::WpFractionalScaleV1, ()> for State {
    fn event(state: &mut State, _: &wp_fractional_scale_v1::WpFractionalScaleV1, event: wp_fractional_scale_v1::Event, _: &(), _: &Connection, _: &QueueHandle<State>) {
        if let wp_fractional_scale_v1::Event::PreferredScale { scale } = event {
            state.scale = scale as f32 / SCALE_PARTS;
            state.sender.send(Event::Scale(state.scale));
        }
    }
}

impl Dispatch<wl_seat::WlSeat, ()> for State {
    fn event(state: &mut State, seat: &wl_seat::WlSeat, event: wl_seat::Event, _: &(), _: &Connection, handle: &QueueHandle<State>) {
        let wl_seat::Event::Capabilities { capabilities: WEnum::Value(capabilities) } = event else { return };
        if capabilities.contains(wl_seat::Capability::Pointer) && state.pointer.is_none() {
            let pointer = seat.get_pointer(handle, ());
            state.cursor = state.cursors.as_ref().map(|cursors| cursors.get_pointer(&pointer, handle, ()));
            state.pointer = Some(pointer);
        }
    }
}

impl Dispatch<wl_pointer::WlPointer, ()> for State {
    fn event(state: &mut State, _: &wl_pointer::WlPointer, event: wl_pointer::Event, _: &(), _: &Connection, handle: &QueueHandle<State>) {
        let moved = |x: f64, y: f64| Event::Moved(x as f32 * state.scale, y as f32 * state.scale);
        match event {
            wl_pointer::Event::Enter { serial, surface_x, surface_y, .. } => {
                // Everything can be clicked.
                if let Some(cursor) = &state.cursor {
                    cursor.set_shape(serial, cursor_device::Shape::Pointer);
                }
                state.sender.send(moved(surface_x, surface_y));
            }
            wl_pointer::Event::Motion { surface_x, surface_y, .. } => state.sender.send(moved(surface_x, surface_y)),
            wl_pointer::Event::Leave { .. } => state.sender.send(Event::Left),
            wl_pointer::Event::Button { serial, button: LEFT_BUTTON, state: WEnum::Value(button), .. } => {
                if button == wl_pointer::ButtonState::Released {
                    return state.sender.send(Event::Released);
                }
                if let (Some(activation), Some(seat)) = (&state.activation, &state.seat) {
                    let token = activation.get_activation_token(handle, ());
                    token.set_serial(serial, seat);
                    token.set_surface(&state.surface);
                    token.commit();
                }
                state.sender.send(Event::Pressed);
            }
            _ => {}
        }
    }
}

impl Dispatch<xdg_activation_token_v1::XdgActivationTokenV1, ()> for State {
    fn event(state: &mut State, token: &xdg_activation_token_v1::XdgActivationTokenV1, event: xdg_activation_token_v1::Event, _: &(), _: &Connection, _: &QueueHandle<State>) {
        if let xdg_activation_token_v1::Event::Done { token: text } = event {
            state.sender.send(Event::Token(text));
            token.destroy();
        }
    }
}

impl Dispatch<wl_buffer::WlBuffer, Arc<AtomicBool>> for State {
    fn event(_: &mut State, _: &wl_buffer::WlBuffer, event: wl_buffer::Event, used: &Arc<AtomicBool>, _: &Connection, _: &QueueHandle<State>) {
        if let wl_buffer::Event::Release = event {
            used.store(false, Ordering::Release);
        }
    }
}

impl Dispatch<wl_registry::WlRegistry, GlobalListContents> for State {
    fn event(_: &mut State, _: &wl_registry::WlRegistry, _: wl_registry::Event, _: &GlobalListContents, _: &Connection, _: &QueueHandle<State>) {}
}

delegate_noop!(State: ignore wl_compositor::WlCompositor);
delegate_noop!(State: ignore wl_surface::WlSurface);
delegate_noop!(State: ignore wl_shm::WlShm);
delegate_noop!(State: ignore wl_shm_pool::WlShmPool);
delegate_noop!(State: ignore zwlr_layer_shell_v1::ZwlrLayerShellV1);
delegate_noop!(State: ignore wp_viewporter::WpViewporter);
delegate_noop!(State: ignore wp_viewport::WpViewport);
delegate_noop!(State: ignore wp_fractional_scale_manager_v1::WpFractionalScaleManagerV1);
delegate_noop!(State: ignore cursor_manager::WpCursorShapeManagerV1);
delegate_noop!(State: ignore cursor_device::WpCursorShapeDeviceV1);
delegate_noop!(State: ignore xdg_activation_v1::XdgActivationV1);
