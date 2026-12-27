//! Draws a scene with the processor, like the shaders do with the graphics card.

use crate::scene::{Part, Shot, Texture, NEAR};
use glam::{Vec2, Vec3, Vec4};
use tiny_skia::{Pixmap, PremultipliedColorU8};

const SAMPLES: usize = 2; // in each direction

/// A corner in the picture. Everything is divided by its distance: it is then a plane in the picture.
#[derive(Clone, Copy)]
struct Corner {
    x: f32,
    y: f32,
    near: f32,
    normal: Vec3,
    uv: Vec2,
    shade: f32,
}

struct Triangle<'a> {
    corners: [Corner; 3],
    area: f32,
    pixels: Option<Pixels<'a>>,
    pixelated: bool,
    ink: Vec4,
    /// What is seen through does not hide what comes next.
    hides: bool,
}

#[derive(Clone, Copy)]
struct Pixels<'a> {
    pixels: &'a [PremultipliedColorU8],
    width: i32,
    height: i32,
}

impl<'a> Pixels<'a> {
    fn new(texture: &'a Texture) -> Pixels<'a> {
        let pixels = &texture.pixels;
        Pixels { pixels: pixels.pixels(), width: pixels.width() as i32, height: pixels.height() as i32 }
    }

    /// The picture is repeated.
    fn at(&self, x: i32, y: i32) -> Vec4 {
        let color = self.pixels[(y.rem_euclid(self.height) * self.width + x.rem_euclid(self.width)) as usize];
        Vec4::new(color.red() as f32, color.green() as f32, color.blue() as f32, color.alpha() as f32) / 255.0
    }

    fn color(&self, uv: Vec2, pixelated: bool) -> Vec4 {
        let place = uv.fract_gl() * Vec2::new(self.width as f32, self.height as f32);
        if pixelated {
            return self.at(place.x as i32, place.y as i32);
        }
        let place = place - 0.5;
        let (corner, inside) = (place.floor(), place - place.floor());
        let (x, y) = (corner.x as i32, corner.y as i32);
        let line = |y: i32| self.at(x, y).lerp(self.at(x + 1, y), inside.x);
        line(y).lerp(line(y + 1), inside.y)
    }
}

pub fn draw(shot: &Shot, width: u32, height: u32) -> Option<Pixmap> {
    let mut target = Pixmap::new(width, height)?;
    let (columns, rows) = (width as usize * SAMPLES, height as usize * SAMPLES);
    let mut triangles = vec![];
    for part in &shot.parts {
        project(shot, part, columns as f32, rows as f32, &mut triangles);
    }
    // Each core draws a band of the picture.
    let cores = std::thread::available_parallelism().map_or(1, |cores| cores.get());
    let band = (height as usize).div_ceil(cores);
    let light = shot.light;
    std::thread::scope(|scope| {
        for (index, pixels) in target.pixels_mut().chunks_mut(band * width as usize).enumerate() {
            let triangles = &triangles;
            scope.spawn(move || {
                let mut canvas = Canvas {
                    columns,
                    top: index * band * SAMPLES,
                    colors: vec![Vec4::ZERO; pixels.len() * SAMPLES * SAMPLES],
                    depths: vec![0.0; pixels.len() * SAMPLES * SAMPLES],
                };
                for triangle in triangles {
                    canvas.triangle(triangle, light);
                }
                canvas.finish(pixels, width as usize);
            });
        }
    });
    Some(target)
}

fn project<'a>(shot: &Shot, part: &'a Part, columns: f32, rows: f32, triangles: &mut Vec<Triangle<'a>>) {
    let (place, turn) = (shot.view * part.transform, part.turn());
    let corners: Vec<(Vec4, Vec3, Vec3)> = part.mesh.vertices.iter()
        .map(|v| (place * Vec3::from(v.position).extend(1.0), turn * Vec3::from(v.normal), Vec2::from(v.uv).extend(v.shade)))
        .collect();
    let pixels = part.texture.as_deref().map(Pixels::new);
    for indices in part.mesh.indices.chunks_exact(3) {
        // Cuts what is behind the camera: a triangle can then have four corners.
        let mut kept = vec![];
        for i in 0..3 {
            let (a, b) = (corners[indices[i] as usize], corners[indices[(i + 1) % 3] as usize]);
            if a.0.w >= NEAR {
                kept.push(a);
            }
            if (a.0.w >= NEAR) != (b.0.w >= NEAR) {
                let ratio = (NEAR - a.0.w) / (b.0.w - a.0.w);
                kept.push((a.0.lerp(b.0, ratio), a.1.lerp(b.1, ratio), a.2.lerp(b.2, ratio)));
            }
        }
        let kept: Vec<Corner> = kept.into_iter().map(|(place, normal, rest)| {
            let near = 1.0 / place.w;
            let (x, y) = (place.x * near, place.y * near);
            Corner { x: (x + 1.0) / 2.0 * columns, y: (1.0 - y) / 2.0 * rows, near, normal: normal * near, uv: rest.truncate() * near, shade: rest.z * near }
        }).collect();
        for last in 2..kept.len() {
            let corners @ [a, b, c] = [kept[0], kept[last - 1], kept[last]];
            let area = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
            if area.abs() > 1e-6 {
                triangles.push(Triangle { corners, area, pixels, pixelated: part.pixelated, ink: part.ink().into(), hides: !part.see_through() });
            }
        }
    }
}

struct Canvas {
    columns: usize,
    /// First line of this band.
    top: usize,
    colors: Vec<Vec4>,
    /// Inverse of the distance: 0 is infinitely far.
    depths: Vec<f32>,
}

impl Canvas {
    fn triangle(&mut self, triangle: &Triangle, light: Vec3) {
        let [a, b, c] = triangle.corners;
        let ambient = 1.0 - light.length();
        // Seen from behind, a side has its light on the other side.
        let light = if triangle.area < 0.0 { light } else { -light };
        let rows = self.colors.len() / self.columns;
        let clamp = |value: f32, max: usize| value.clamp(0.0, max as f32) as usize;
        let top = clamp((a.y.min(b.y).min(c.y) - 0.5).ceil() - self.top as f32, rows);
        let bottom = clamp((a.y.max(b.y).max(c.y) + 0.5).floor() - self.top as f32, rows);
        for row in top..bottom {
            let y = (row + self.top) as f32 + 0.5;
            // The place in the triangle changes by the same amount for each pixel of the line.
            let share = |p: Corner, q: Corner| ((p.x * q.y - q.x * p.y - y * (p.x - q.x)) / triangle.area, (p.y - q.y) / triangle.area);
            let shares = [share(b, c), share(c, a), share(a, b)];
            let (mut from, mut to) = (0.0f32, self.columns as f32);
            for (start, step) in shares {
                let edge = -start / step - 0.5;
                if step > 0.0 {
                    from = from.max(edge.ceil());
                } else if step < 0.0 {
                    to = to.min(edge.ceil());
                } else if start < 0.0 {
                    to = 0.0;
                }
            }
            for column in from as usize..to.max(0.0) as usize {
                let [i, j, k] = shares.map(|(start, step)| start + step * (column as f32 + 0.5));
                let near = a.near * i + b.near * j + c.near * k;
                let index = row * self.columns + column;
                if near < self.depths[index] {
                    continue;
                }
                let mut color = triangle.ink;
                if let Some(pixels) = &triangle.pixels {
                    color *= pixels.color((a.uv * i + b.uv * j + c.uv * k) / near, triangle.pixelated);
                }
                if color.w < if triangle.hides { 0.5 } else { 0.004 } {
                    continue;
                }
                if triangle.hides {
                    color /= color.w;
                }
                let normal = (a.normal * i + b.normal * j + c.normal * k).normalize_or_zero();
                let shade = (a.shade * i + b.shade * j + c.shade * k) / near * (ambient + normal.dot(light).max(0.0));
                let under = &mut self.colors[index];
                *under = (color * Vec4::new(shade, shade, shade, 1.0)).min(Vec4::ONE) + *under * (1.0 - color.w);
                if triangle.hides {
                    self.depths[index] = near;
                }
            }
        }
    }

    /// Average of the samples of each pixel.
    fn finish(&self, pixels: &mut [PremultipliedColorU8], width: usize) {
        for (y, line) in pixels.chunks_exact_mut(width).enumerate() {
            for (x, pixel) in line.iter_mut().enumerate() {
                let mut sum = Vec4::ZERO;
                for row in 0..SAMPLES {
                    let first = (y * SAMPLES + row) * self.columns + x * SAMPLES;
                    sum += self.colors[first..first + SAMPLES].iter().sum::<Vec4>();
                }
                let [r, g, b, a] = (sum / (SAMPLES * SAMPLES) as f32 * 255.0 + 0.5).to_array().map(|part| part as u8);
                *pixel = PremultipliedColorU8::from_rgba(r.min(a), g.min(a), b.min(a), a).unwrap_or(PremultipliedColorU8::TRANSPARENT);
            }
        }
    }
}
