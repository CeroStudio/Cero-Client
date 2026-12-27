//! libhusk, the same file as the launcher (husk/include/husk.h). It is loaded while running: if it is missing or
//! damaged, the bootstrapper still starts, and installs it again.

use std::ffi::{c_char, c_int, c_void};
use std::sync::OnceLock;

const ABI: u32 = 2;
const FILE: &str = if cfg!(windows) {
    "husk.dll"
} else if cfg!(target_os = "macos") {
    "libhusk.dylib"
} else {
    "libhusk.so"
};

#[repr(C)]
pub struct Husk {
    _private: [u8; 0],
}

pub type Give = unsafe extern "C" fn(*mut c_void, *const u8, usize);

#[repr(C)]
pub struct HuskHost {
    pub user: *mut c_void,
    pub read: unsafe extern "C" fn(*mut c_void, *const c_char, Give, *mut c_void) -> c_int,
    pub event: unsafe extern "C" fn(*mut c_void, *const c_char, *const c_char, *const c_char),
    pub log: unsafe extern "C" fn(*mut c_void, *const c_char),
}

macro_rules! functions {
    ($($name:ident($($arg:ident: $type:ty),*) $(-> $result:ty)?;)*) => {
        struct Functions { $($name: unsafe extern "C" fn($($type),*) $(-> $result)?),* }

        impl Functions {
            unsafe fn find(library: &libloading::Library) -> Result<Functions, libloading::Error> {
                Ok(Functions { $($name: *library.get(concat!(stringify!($name), "\0").as_bytes())?),* })
            }
        }

        $(pub unsafe fn $name($($arg: $type),*) $(-> $result)? {
            (FUNCTIONS.get().expect("libhusk is not loaded").$name)($($arg),*)
        })*
    };
}

functions! {
    husk_abi() -> u32;
    husk_create(host: *const HuskHost, title: *const c_char, width: c_int, height: c_int) -> *mut Husk;
    husk_run(husk: *const Husk) -> c_int;
    husk_quit(husk: *const Husk);
    husk_hide(husk: *const Husk);
    husk_minimize(husk: *const Husk);
    husk_load_theme(husk: *const Husk, path: *const c_char) -> c_int;
    husk_load(husk: *const Husk, path: *const c_char) -> c_int;
    husk_set(husk: *const Husk, id: *const c_char, name: *const c_char, value: *const c_char) -> c_int;
    husk_set_color(husk: *const Husk, name: *const c_char, value: *const c_char) -> c_int;
    husk_set_picture(husk: *const Husk, name: *const c_char, data: *const u8, size: usize, max_side: u32) -> c_int;
    husk_add_language(husk: *const Husk, code: *const c_char, path: *const c_char) -> c_int;
    husk_set_language(husk: *const Husk, code: *const c_char) -> c_int;
    husk_translate(husk: *const Husk, key: *const c_char, give: Give, target: *mut c_void) -> c_int;
}

static FUNCTIONS: OnceLock<Functions> = OnceLock::new();

/// Before any other function, which cannot be called if this one fails.
pub fn load() -> Result<(), String> {
    let exe = std::env::current_exe().map_err(|e| e.to_string())?;
    let path = exe.with_file_name(FILE);
    let functions = unsafe {
        let library = libloading::Library::new(&path).map_err(|e| e.to_string())?;
        let functions = Functions::find(&library).map_err(|e| e.to_string())?;
        // Never unloaded: its threads may still run.
        std::mem::forget(library);
        functions
    };
    let _ = FUNCTIONS.set(functions);
    match unsafe { husk_abi() } {
        ABI => Ok(()),
        abi => Err(format!("{FILE}: version {abi} instead of {ABI}")),
    }
}
