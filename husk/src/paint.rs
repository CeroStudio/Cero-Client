//! Shapes, on a part of the window.

use crate::style::Color;
use tiny_skia::{BlendMode, FillRule, LineCap, Paint, Path, PathBuilder, Pixmap, PixmapPaint, PremultipliedColorU8, Rect, Stroke, Transform};

/// Left, top, right, bottom, in real pixels.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Area {
    pub x0: i32,
    pub y0: i32,
    pub x1: i32,
    pub y1: i32,
}

impl Area {
    pub fn width(&self) -> i32 {
        self.x1 - self.x0
    }

    pub fn height(&self) -> i32 {
        self.y1 - self.y0
    }

    pub fn is_empty(&self) -> bool {
        self.x1 <= self.x0 || self.y1 <= self.y0
    }

    pub fn union(self, other: Area) -> Area {
        Area { x0: self.x0.min(other.x0), y0: self.y0.min(other.y0), x1: self.x1.max(other.x1), y1: self.y1.max(other.y1) }
    }

    pub fn intersect(self, other: Area) -> Area {
        Area { x0: self.x0.max(other.x0), y0: self.y0.max(other.y0), x1: self.x1.min(other.x1), y1: self.y1.min(other.y1) }
    }
}

/// Copies the pixels of an area. Each picture has its own place in the window.
pub fn copy(from: &Pixmap, from_area: Area, to: &mut Pixmap, to_area: Area) {
    let common = from_area.intersect(to_area);
    if common.is_empty() {
        return;
    }
    let width = common.width() as usize;
    for y in common.y0..common.y1 {
        let source = ((y - from_area.y0) * from_area.width() + common.x0 - from_area.x0) as usize;
        let target = ((y - to_area.y0) * to_area.width() + common.x0 - to_area.x0) as usize;
        to.pixels_mut()[target..target + width].copy_from_slice(&from.pixels()[source..source + width]);
    }
}

pub fn ink(color: Color) -> Paint<'static> {
    let mut paint = Paint { anti_alias: true, ..Paint::default() };
    let part = |value: f32| value.clamp(0.0, 1.0);
    if let Some(color) = tiny_skia::Color::from_rgba(part(color.r), part(color.g), part(color.b), part(color.a)) {
        paint.set_color(color);
    }
    paint
}

/// Nothing is painted outside the area.
pub struct Painter {
    pub pixels: Pixmap,
    pub area: Area,
}

impl Painter {
    pub fn new(area: Area) -> Option<Painter> {
        let pixels = Pixmap::new(area.width().try_into().ok()?, area.height().try_into().ok()?)?;
        Some(Painter { pixels, area })
    }

    fn path(&self, area: Area, radius: [f32; 4], inset: f32) -> Option<Path> {
        let left = (area.x0 - self.area.x0) as f32 + inset;
        let top = (area.y0 - self.area.y0) as f32 + inset;
        let right = (area.x1 - self.area.x0) as f32 - inset;
        let bottom = (area.y1 - self.area.y0) as f32 - inset;
        if right <= left || bottom <= top {
            return None;
        }
        let limit = (right - left).min(bottom - top) / 2.0;
        let [a, b, c, d] = radius.map(|r| (r - inset).clamp(0.0, limit));
        // Distance of the handles for a quarter of circle.
        let k = 1.0 - 0.552_285;
        let mut path = PathBuilder::new();
        path.move_to(left + a, top);
        path.line_to(right - b, top);
        path.cubic_to(right - b * k, top, right, top + b * k, right, top + b);
        path.line_to(right, bottom - c);
        path.cubic_to(right, bottom - c * k, right - c * k, bottom, right - c, bottom);
        path.line_to(left + d, bottom);
        path.cubic_to(left + d * k, bottom, left, bottom - d * k, left, bottom - d);
        path.line_to(left, top + a);
        path.cubic_to(left, top + a * k, left + a * k, top, left + a, top);
        path.close();
        path.finish()
    }

    pub fn fill(&mut self, area: Area, radius: [f32; 4], color: Color) {
        if color.a <= 0.0 || area.intersect(self.area).is_empty() {
            return;
        }
        if radius == [0.0; 4] {
            let seen = area.intersect(self.area);
            let (x, y) = ((seen.x0 - self.area.x0) as f32, (seen.y0 - self.area.y0) as f32);
            if let Some(rect) = Rect::from_xywh(x, y, seen.width() as f32, seen.height() as f32) {
                self.pixels.fill_rect(rect, &ink(color), Transform::identity(), None);
            }
        } else if let Some(path) = self.path(area, radius, 0.0) {
            self.pixels.fill_path(&path, &ink(color), FillRule::Winding, Transform::identity(), None);
        }
    }

    /// Line inside the area.
    pub fn outline(&mut self, area: Area, radius: [f32; 4], width: f32, color: Color) {
        if color.a <= 0.0 || area.intersect(self.area).is_empty() {
            return;
        }
        if let Some(path) = self.path(area, radius, width / 2.0) {
            let stroke = Stroke { width, ..Stroke::default() };
            self.pixels.stroke_path(&path, &ink(color), &stroke, Transform::identity(), None);
        }
    }

    /// Makes everything outside of the rounded corners transparent.
    pub fn cut_corners(&mut self, area: Area, radius: [f32; 4]) {
        let [a, b, c, d] = radius;
        for (radius, right, bottom) in [(a, false, false), (b, true, false), (c, true, true), (d, false, true)] {
            let side = radius.ceil() as i32;
            let x0 = if right { area.x1 - side } else { area.x0 };
            let y0 = if bottom { area.y1 - side } else { area.y0 };
            let corner = Area { x0, y0, x1: x0 + side, y1: y0 + side }.intersect(self.area);
            let center_x = if right { area.x1 as f32 - radius } else { area.x0 as f32 + radius };
            let center_y = if bottom { area.y1 as f32 - radius } else { area.y0 as f32 + radius };
            for y in corner.y0..corner.y1 {
                for x in corner.x0..corner.x1 {
                    let distance = (x as f32 + 0.5 - center_x).hypot(y as f32 + 0.5 - center_y);
                    let covered = (radius - distance + 0.5).clamp(0.0, 1.0);
                    let index = (y - self.area.y0) * self.area.width() + x - self.area.x0;
                    let pixel = &mut self.pixels.pixels_mut()[index as usize];
                    let part = |value: u8| (value as f32 * covered) as u8;
                    let cut = PremultipliedColorU8::from_rgba(part(pixel.red()), part(pixel.green()), part(pixel.blue()), part(pixel.alpha()));
                    *pixel = cut.unwrap_or(PremultipliedColorU8::TRANSPARENT);
                }
            }
        }
    }

    pub fn picture(&mut self, picture: &Pixmap, x: i32, y: i32, opacity: f32, multiply: bool) {
        let blend_mode = if multiply { BlendMode::Multiply } else { BlendMode::SourceOver };
        let paint = PixmapPaint { opacity: opacity.clamp(0.0, 1.0), blend_mode, ..PixmapPaint::default() };
        self.pixels.draw_pixmap(x - self.area.x0, y - self.area.y0, picture.as_ref(), &paint, Transform::identity(), None);
    }

    /// A quarter of circle that turns, on a pale circle.
    pub fn spinner(&mut self, area: Area, turn: f32, color: Color) {
        let width = (area.width() as f32 / 28.0).max(1.5);
        let radius = area.width().min(area.height()) as f32 / 2.0 - width;
        let x = (area.x0 + area.x1) as f32 / 2.0 - self.area.x0 as f32;
        let y = (area.y0 + area.y1) as f32 / 2.0 - self.area.y0 as f32;
        let stroke = Stroke { width, line_cap: LineCap::Round, ..Stroke::default() };
        for (length, color) in [(1.0, color.fade(0.1)), (0.25, color)] {
            let mut path = PathBuilder::new();
            for step in 0..=48 {
                let (sin, cos) = ((turn + length * step as f32 / 48.0) * std::f32::consts::TAU).sin_cos();
                let (x, y) = (x + cos * radius, y + sin * radius);
                if step == 0 { path.move_to(x, y) } else { path.line_to(x, y) }
            }
            if let Some(path) = path.finish() {
                self.pixels.stroke_path(&path, &ink(color), &stroke, Transform::identity(), None);
            }
        }
    }

    /// Paints only in a part of the area.
    pub fn clipped(&mut self, area: Area, paint: impl FnOnce(&mut Painter)) {
        let Some(mut inner) = Some(area.intersect(self.area)).filter(|a| !a.is_empty()).and_then(Painter::new) else { return };
        copy(&self.pixels, self.area, &mut inner.pixels, inner.area);
        paint(&mut inner);
        copy(&inner.pixels, inner.area, &mut self.pixels, self.area);
    }
}
