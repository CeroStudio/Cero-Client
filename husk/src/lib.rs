//! Husk UI: a small interface library. The screens are XML files, the behavior is in the application.

mod blocks;
mod clipboard;
mod ffi;
mod image;
mod lang;
#[cfg(all(unix, not(target_vendor = "apple")))]
mod layer;
mod layout;
mod model;
#[cfg(not(all(unix, not(target_vendor = "apple"))))]
mod native;
mod output;
mod paint;
mod popup;
mod scene;
mod skin;
mod software;
mod style;
mod text;
mod ui;
mod vulkan;
#[cfg(all(unix, not(target_vendor = "apple")))]
mod wayland;
mod window;
#[cfg(all(unix, not(target_vendor = "apple")))]
mod x11;
