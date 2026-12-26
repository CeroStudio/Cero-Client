//! Pictures: PNG for photos and skins, a small part of SVG for icons.

use std::str::FromStr;
use svgtypes::{SimplePathSegment, SimplifyingPathParser};
use tiny_skia::{FillRule, LineCap, LineJoin, Paint, Path, PathBuilder, Pixmap, PremultipliedColorU8, Stroke, Transform};

/// Pictures come from other players too: refuse those made to fill the memory.
const MAX_SIDE: u32 = 4096;

pub fn decode_png(data: &[u8]) -> Result<Pixmap, String> {
    let error = |e: png::DecodingError| format!("image illisible : {e}");
    let mut decoder = png::Decoder::new_with_limits(std::io::Cursor::new(data), png::Limits { bytes: 80 * 1024 * 1024 });
    decoder.set_transformations(png::Transformations::normalize_to_color8() | png::Transformations::ALPHA);
    let mut reader = decoder.read_info().map_err(error)?;
    let (width, height) = (reader.info().width, reader.info().height);
    if width > MAX_SIDE || height > MAX_SIDE {
        return Err(format!("image trop grande : {width} x {height}"));
    }
    let mut buffer = vec![0; reader.output_buffer_size().ok_or("image trop grande")?];
    let info = reader.next_frame(&mut buffer).map_err(error)?;
    let mut picture = Pixmap::new(width, height).ok_or("image vide")?;
    let channels = info.color_type.samples();
    for (pixel, source) in picture.pixels_mut().iter_mut().zip(buffer[..info.buffer_size()].chunks_exact(channels)) {
        let [r, g, b, a] = match *source {
            [r, g, b, a] => [r, g, b, a],
            [r, g, b] => [r, g, b, 255],
            [gray, a] => [gray, gray, gray, a],
            [gray] => [gray, gray, gray, 255],
            _ => return Err("couleurs non prises en charge".into()),
        };
        *pixel = tiny_skia::ColorU8::from_rgba(r, g, b, a).premultiply();
    }
    Ok(picture)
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

    #[test]
    fn refuses_bad_pictures() {
        assert!(decode_png(b"not a picture").is_err());
        let mut huge = Vec::new();
        let mut encoder = png::Encoder::new(&mut huge, 100_000, 1);
        encoder.set_color(png::ColorType::Grayscale);
        encoder.write_header().unwrap().write_image_data(&vec![0; 100_000]).unwrap();
        assert!(decode_png(&huge).unwrap_err().contains("trop grande"));
    }

    #[test]
    fn reads_icons() {
        let icon = Icon::parse(r#"<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M5 3l14 9"/><circle cx="4" cy="4" r="2"/></svg>"#).unwrap();
        assert_eq!((icon.lines.len(), icon.fill.len(), icon.stroke), (2, 0, 2.0));
    }
}
