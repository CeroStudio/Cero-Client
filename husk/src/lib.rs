//! Husk UI: a small interface library. The screens are XML files, the behavior is in the application.

mod clipboard;
mod ffi;
mod image;
mod lang;
mod layout;
mod output;
mod paint;
mod skin;
mod style;
mod text;
mod ui;
#[cfg(all(unix, not(target_vendor = "apple")))]
mod wayland;
mod window;
