//! Pictures: photos and skins, a small part of SVG for icons.

use image::ImageDecoder;
use std::io::Cursor;
use std::str::FromStr;
use svgtypes::{SimplePathSegment, SimplifyingPathParser};
use tiny_skia::{FillRule, LineCap, LineJoin, Paint, Path, PathBuilder, Pixmap, PremultipliedColorU8, Stroke, Transform};

/// Pictures come from other players too: refuse those made to fill the memory.
const MAX_SIDE: u32 = 10_000;
const MAX_BYTES: u64 = 100 * 1024 * 1024;

/// PNG, JPEG, GIF (first image), WebP or BMP. Reduced if a side is longer than `max`, unless it is 0.
pub fn decode(data: &[u8], max: u32) -> Result<Pixmap, String> {
    let error = |e: image::ImageError| format!("image illisible : {e}");
    let mut reader = image::ImageReader::new(Cursor::new(data)).with_guessed_format().map_err(|e| e.to_string())?;
    let mut limits = image::Limits::default();
    (limits.max_image_width, limits.max_image_height) = (Some(MAX_SIDE), Some(MAX_SIDE));
    limits.max_alloc = Some(MAX_BYTES);
    reader.limits(limits);
    let mut decoder = reader.into_decoder().map_err(error)?;
    if decoder.total_bytes() > MAX_BYTES {
        return Err("image trop grande".into());
    }
    // Phones turn the photos with a note in the file.
    let turned = decoder.orientation().unwrap_or(image::metadata::Orientation::NoTransforms);
    let mut read = image::DynamicImage::from_decoder(decoder).map_err(error)?;
    read.apply_orientation(turned);
    let read = read.into_rgba8();
    let (width, height) = read.dimensions();
    let mut picture = Pixmap::new(width, height).ok_or("image vide")?;
    for (pixel, source) in picture.pixels_mut().iter_mut().zip(read.pixels()) {
        let [r, g, b, a] = source.0;
        *pixel = tiny_skia::ColorU8::from_rgba(r, g, b, a).premultiply();
    }
    let longest = width.max(height);
    if max == 0 || longest <= max {
        return Ok(picture);
    }
    let side = |pixels: u32| ((pixels as f32 * max as f32 / longest as f32).round() as u32).max(1);
    resize(&picture, side(width), side(height), false).ok_or_else(|| "image vide".into())
}

/// Resizes with the average of the covered pixels: a reduced logo stays smooth.
pub fn resize(source: &Pixmap, width: u32, height: u32, pixelated: bool) -> Option<Pixmap> {
    let mut target = Pixmap::new(width, height)?;
    let (step_x, step_y) = (source.width() as f32 / width as f32, source.height() as f32 / height as f32);
    let pixels = source.pixels();
    let at = |x: u32, y: u32| pixels[(y.min(source.height() - 1) * source.width() + x.min(source.width() - 1)) as usize];
    for y in 0..height {
        for x in 0..width {
            let (left, top) = (x as f32 * step_x, y as f32 * step_y);
            let color = if pixelated {
                at((left + step_x / 2.0) as u32, (top + step_y / 2.0) as u32)
            } else {
                // At least one pixel wide, for an enlarged picture to be smooth too.
                average(&at, left + step_x / 2.0, top + step_y / 2.0, step_x.max(1.0), step_y.max(1.0))
            };
            target.pixels_mut()[(y * width + x) as usize] = color;
        }
    }
    Some(target)
}

fn average(at: &impl Fn(u32, u32) -> PremultipliedColorU8, x: f32, y: f32, w: f32, h: f32) -> PremultipliedColorU8 {
    let (x0, x1, y0, y1) = ((x - w / 2.0).max(0.0), x + w / 2.0, (y - h / 2.0).max(0.0), y + h / 2.0);
    let mut sum = [0.0; 4];
    let mut total = 0.0;
    for row in y0 as u32..y1.ceil() as u32 {
        let cover_y = (row as f32 + 1.0).min(y1) - (row as f32).max(y0);
        for column in x0 as u32..x1.ceil() as u32 {
            let cover = cover_y * ((column as f32 + 1.0).min(x1) - (column as f32).max(x0));
            let color = at(column, row);
            for (part, value) in sum.iter_mut().zip([color.red(), color.green(), color.blue(), color.alpha()]) {
                *part += value as f32 * cover;
            }
            total += cover;
        }
    }
    let [r, g, b, a] = sum.map(|part| (part / total).round() as u8);
    PremultipliedColorU8::from_rgba(r.min(a), g.min(a), b.min(a), a).unwrap_or(PremultipliedColorU8::TRANSPARENT)
}

/// An icon drawn in the color of the text.
pub struct Icon {
    width: f32,
    fill: Vec<Path>,
    lines: Vec<Path>,
    stroke: f32,
}

impl Icon {
    pub fn parse(svg: &str) -> Result<Icon, String> {
        let document = roxmltree::Document::parse(svg).map_err(|e| e.to_string())?;
        let root = document.root_element();
        let view = root.attribute("viewBox").unwrap_or("0 0 24 24");
        let view: Vec<f32> = view.split_whitespace().filter_map(|n| n.parse().ok()).collect();
        let width = *view.get(2).filter(|w| **w > 0.0).ok_or("viewBox invalide")?;
        let mut icon = Icon { width, fill: vec![], lines: vec![], stroke: 0.0 };
        for node in root.descendants().filter(|n| n.is_element()) {
            let number = |name: &str| node.attribute(name).and_then(|n| f32::from_str(n).ok()).unwrap_or(0.0);
            let mut path = PathBuilder::new();
            match node.tag_name().name() {
                "path" => add_path(&mut path, node.attribute("d").unwrap_or(""))?,
                "circle" => path.push_circle(number("cx"), number("cy"), number("r")),
                "rect" => {
                    if let Some(rect) = tiny_skia::Rect::from_xywh(number("x"), number("y"), number("width"), number("height")) {
                        path.push_rect(rect);
                    }
                }
                _ => continue,
            }
            // Like the browsers, these attributes also come from the parent.
            let inherited = |name| node.ancestors().find_map(|n| n.attribute(name));
            let Some(path) = path.finish() else { continue };
            if inherited("fill") != Some("none") {
                icon.fill.push(path.clone());
            }
            if inherited("stroke").is_some_and(|stroke| stroke != "none") {
                icon.stroke = inherited("stroke-width").and_then(|n| n.parse().ok()).unwrap_or(1.0);
                icon.lines.push(path);
            }
        }
        Ok(icon)
    }

    pub fn draw(&self, target: &mut Pixmap, paint: &Paint, x: f32, y: f32, size: f32, stroke: Option<f32>) {
        let scale = size / self.width;
        let place = Transform::from_row(scale, 0.0, 0.0, scale, x, y);
        for path in &self.fill {
            target.fill_path(path, paint, FillRule::Winding, place, None);
        }
        let width = stroke.unwrap_or(self.stroke);
        let stroke = Stroke { width, line_cap: LineCap::Round, line_join: LineJoin::Round, ..Stroke::default() };
        for path in &self.lines {
            target.stroke_path(path, paint, &stroke, place, None);
        }
    }
}

fn add_path(path: &mut PathBuilder, data: &str) -> Result<(), String> {
    for segment in SimplifyingPathParser::from(data) {
        match segment.map_err(|e| e.to_string())? {
            SimplePathSegment::MoveTo { x, y } => path.move_to(x as f32, y as f32),
            SimplePathSegment::LineTo { x, y } => path.line_to(x as f32, y as f32),
            SimplePathSegment::CurveTo { x1, y1, x2, y2, x, y } => {
                path.cubic_to(x1 as f32, y1 as f32, x2 as f32, y2 as f32, x as f32, y as f32)
            }
            SimplePathSegment::Quadratic { x1, y1, x, y } => path.quad_to(x1 as f32, y1 as f32, x as f32, y as f32),
            SimplePathSegment::ClosePath => path.close(),
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reduces_smoothly() {
        let mut source = Pixmap::new(4, 4).unwrap();
        for (i, pixel) in source.pixels_mut().iter_mut().enumerate() {
            let value = if i % 2 == 0 { 255 } else { 0 };
            *pixel = PremultipliedColorU8::from_rgba(value, value, value, 255).unwrap();
        }
        let small = resize(&source, 1, 1, false).unwrap();
        assert!((127..=128).contains(&small.pixels()[0].red()));
        assert_eq!(resize(&source, 8, 8, false).unwrap().width(), 8);
    }

    fn encoded(width: u32, height: u32, format: image::ImageFormat) -> Vec<u8> {
        let mut data = Cursor::new(vec![]);
        image::RgbImage::from_pixel(width, height, image::Rgb([200, 40, 40])).write_to(&mut data, format).unwrap();
        data.into_inner()
    }

    #[test]
    fn reads_and_reduces_pictures() {
        use image::ImageFormat::{Bmp, Gif, Jpeg, Png, WebP};
        for format in [Png, Jpeg, Gif, WebP, Bmp] {
            let picture = decode(&encoded(40, 20, format), 10).unwrap();
            assert_eq!((picture.width(), picture.height()), (10, 5), "{format:?}");
            let red = picture.pixels()[0];
            assert!(red.red() > 180 && red.green() < 60 && red.alpha() == 255, "{format:?}");
        }
        assert_eq!(decode(&encoded(40, 20, Png), 0).unwrap().width(), 40);
        // The same photo, taken with the phone on its side.
        let mut photo = encoded(40, 20, Jpeg);
        let note = b"\xff\xe1\x00\x22Exif\0\0II\x2a\0\x08\0\0\0\x01\0\x12\x01\x03\0\x01\0\0\0\x06\0\0\0\0\0\0\0";
        photo.splice(2..2, note.iter().copied());
        assert_eq!(decode(&photo, 0).unwrap().width(), 20);
    }

    #[test]
    fn refuses_bad_pictures() {
        assert!(decode(b"not a picture", 0).is_err());
        assert!(decode(&encoded(MAX_SIDE + 1, 1, image::ImageFormat::Png), 0).is_err());
        // The header is enough to know that this one would fill the memory.
        let mut huge = b"BM\0\0\0\0\0\0\0\0\x36\0\0\0\x28\0\0\0".to_vec();
        huge.extend([9000u32.to_le_bytes(), 9000u32.to_le_bytes(), [1, 0, 24, 0]].concat());
        huge.extend([0; 24]);
        assert!(decode(&huge, 0).unwrap_err().contains("trop grande"));
    }

    #[test]
    fn reads_icons() {
        let icon = Icon::parse(r#"<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M5 3l14 9"/><circle cx="4" cy="4" r="2"/></svg>"#).unwrap();
        assert_eq!((icon.lines.len(), icon.fill.len(), icon.stroke), (2, 0, 2.0));
    }
}
