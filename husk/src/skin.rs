//! Minecraft character in 3D: it is only made of twelve boxes. Alone in the interface, it is drawn without
//! graphics card. In a scene, it is an object like the others.

use crate::scene::{Mesh, Texture, Vertex};
use glam::{Mat4, Vec3 as Point};
use std::cell::RefCell;
use std::rc::Rc;
use tiny_skia::{Pixmap, PremultipliedColorU8};

type Vec3 = [f32; 3];

const SAMPLES: usize = 2; // in each direction, for smooth edges: finish() depends on it
const PIECE: usize = 16; // pixels drawn without computing the perspective again
const DISTANCE: f32 = 68.0;
const MIDDLE: f32 = 16.0; // height of the center of the character
const CAPE: Vec3 = [10.0, 16.0, 1.0];
/// Width and height seen at this distance.
pub const VISIBLE: (f32, f32) = (25.0, 39.0);

struct Part {
    size: Vec3,
    center: Vec3,
    /// Corner of the texture of the part, then of its second layer.
    texture: [(f32, f32); 2],
    layer: f32,
    swing: f32,
    /// The skins of 32 pixels only have one arm and one leg.
    mirrored: bool,
}

impl Part {
    /// Height of the shoulder or of the hip, from the center.
    fn joint(&self) -> f32 {
        self.size[1] / 2.0 - if self.center[1] > 12.0 { 2.0 } else { 0.0 }
    }

    /// The old skins only have a second layer on the head.
    fn has_layer(&self, old: bool) -> bool {
        !old || self.size[1] == 8.0
    }
}

fn parts(slim: bool, old: bool) -> [Part; 6] {
    let arm = if slim { 3.0 } else { 4.0 };
    let part = |size, center, first, second, swing| Part { size, center, texture: [first, second], layer: 0.25, swing, mirrored: false };
    let mut parts = [
        Part { layer: 0.5, ..part([8.0, 8.0, 8.0], [0.0, 28.0, 0.0], (0.0, 0.0), (32.0, 0.0), 0.0) },
        part([8.0, 12.0, 4.0], [0.0, 18.0, 0.0], (16.0, 16.0), (16.0, 32.0), 0.0),
        part([arm, 12.0, 4.0], [-4.0 - arm / 2.0, 18.0, 0.0], (40.0, 16.0), (40.0, 32.0), 1.0),
        part([arm, 12.0, 4.0], [4.0 + arm / 2.0, 18.0, 0.0], (32.0, 48.0), (48.0, 48.0), -1.0),
        part([4.0, 12.0, 4.0], [-2.0, 6.0, 0.0], (0.0, 16.0), (0.0, 32.0), -1.0),
        part([4.0, 12.0, 4.0], [2.0, 6.0, 0.0], (16.0, 48.0), (0.0, 48.0), 1.0),
    ];
    if old {
        for (left, right) in [(3, 2), (5, 4)] {
            parts[left].texture = parts[right].texture;
            parts[left].mirrored = true;
        }
    }
    parts
}

/// A side of a box: top left corner, directions to the right and to the bottom, then place in the texture.
struct Face {
    normal: Vec3,
    corner: Vec3,
    right: Vec3,
    down: Vec3,
    texture: [f32; 4],
}

fn faces([w, h, d]: Vec3, (u, v): (f32, f32), grow: f32, mirrored: bool) -> [Face; 6] {
    let (x, y, z) = (w / 2.0 + grow, h / 2.0 + grow, d / 2.0 + grow);
    let (right, down) = ([2.0 * x, 0.0, 0.0], [0.0, -2.0 * y, 0.0]);
    let face = |normal, corner, right, down, texture| Face { normal, corner, right, down, texture };
    let mut faces = [
        face([0.0, 0.0, 1.0], [-x, y, z], right, down, [u + d, v + d, w, h]),
        face([0.0, 0.0, -1.0], [x, y, -z], [-2.0 * x, 0.0, 0.0], down, [u + 2.0 * d + w, v + d, w, h]),
        face([-1.0, 0.0, 0.0], [-x, y, -z], [0.0, 0.0, 2.0 * z], down, [u, v + d, d, h]),
        face([1.0, 0.0, 0.0], [x, y, z], [0.0, 0.0, -2.0 * z], down, [u + d + w, v + d, d, h]),
        face([0.0, 1.0, 0.0], [-x, y, -z], right, [0.0, 0.0, 2.0 * z], [u + d, v, w, d]),
        face([0.0, -1.0, 0.0], [-x, -y, -z], right, [0.0, 0.0, 2.0 * z], [u + d + w, v, w, d]),
    ];
    if mirrored {
        (faces[2].texture, faces[3].texture) = (faces[3].texture, faces[2].texture);
        for face in &mut faces {
            face.texture[0] += face.texture[2];
            face.texture[2] = -face.texture[2];
        }
    }
    faces
}

/// A box and its second layer, around its joint.
pub struct Limb {
    pub mesh: Rc<Mesh>,
    joint: Point,
    swing: f32,
}

impl Limb {
    /// The walk is between -1 and 1.
    pub fn transform(&self, walk: f32) -> Mat4 {
        Mat4::from_translation(self.joint) * Mat4::from_rotation_x(self.swing * walk * 0.5)
    }
}

pub struct Skin {
    picture: Pixmap,
    slim: bool,
    old: bool,
}

impl Skin {
    pub fn new(picture: Pixmap) -> Result<Skin, String> {
        let (width, height) = (picture.width(), picture.height());
        if width < 64 || !width.is_power_of_two() || (height != width && height * 2 != width) {
            return Err(format!("invalid skin: {width} x {height}"));
        }
        let scale = width / 64;
        let old = height != width;
        // The arms of three pixels leave this column empty.
        let slim = !old && picture.pixel(54 * scale, 20 * scale).is_some_and(|p| p.alpha() == 0);
        Ok(Skin { picture, slim, old })
    }

    /// The character in blocks: its feet are on the ground, and it looks at the front.
    pub fn limbs(&self) -> Vec<Limb> {
        const UNIT: f32 = 0.9375 / 16.0; // the players of the game are a bit smaller than two blocks
        let rows = if self.old { 32.0 } else { 64.0 };
        parts(self.slim, self.old).into_iter().map(|part| {
            let joint = part.joint();
            let mut mesh = Mesh { vertices: vec![], indices: vec![] };
            for (layer, texture) in part.texture.into_iter().enumerate().filter(|(layer, _)| *layer == 0 || part.has_layer(self.old)) {
                for face in faces(part.size, texture, if layer == 1 { part.layer } else { 0.0 }, part.mirrored) {
                    let first = mesh.vertices.len() as u32;
                    let [u, v, w, h] = face.texture;
                    let (corner, right, down) = (Point::from(face.corner), Point::from(face.right), Point::from(face.down));
                    for (x, y) in [(0.0, 1.0), (1.0, 1.0), (1.0, 0.0), (0.0, 0.0)] {
                        let position = (corner + right * x + down * y - Point::Y * joint) * UNIT;
                        mesh.vertices.push(Vertex { position: position.to_array(), normal: face.normal, uv: [(u + w * x) / 64.0, (v + h * y) / rows], shade: 1.0 });
                    }
                    mesh.indices.extend([0, 1, 2, 0, 2, 3].map(|i| first + i));
                }
            }
            Limb { mesh: Rc::new(mesh), joint: (Point::from(part.center) + Point::Y * joint) * UNIT, swing: part.swing }
        }).collect()
    }

    /// Like in the game, a pixel is there or not.
    pub fn texture(&self) -> Rc<Texture> {
        let mut pixels = self.picture.clone();
        for pixel in pixels.pixels_mut() {
            let color = pixel.demultiply();
            *pixel = if color.alpha() > 127 { tiny_skia::ColorU8::from_rgba(color.red(), color.green(), color.blue(), 255).premultiply() } else { PremultipliedColorU8::TRANSPARENT };
        }
        Rc::new(Texture::new(Rc::new(pixels)))
    }

    /// Transparent picture of the character. The angles are in radians, the walk is between -1 and 1.
    /// The cape has the layout of the game: anything else is not drawn.
    pub fn render(&self, cape: Option<&Pixmap>, width: u32, height: u32, yaw: f32, pitch: f32, walk: f32) -> Option<Pixmap> {
        let mut target = Pixmap::new(width, height)?;
        let (w, h) = (width as usize * SAMPLES, height as usize * SAMPLES);
        // The same memory is used for all the images: asking for it each time is slow.
        let (mut colors, mut depths) = BUFFERS.take();
        colors.clear();
        colors.resize(w * h, 0);
        depths.clear();
        depths.resize(w * h, 0.0);
        let mut canvas = Canvas {
            width: w,
            height: h,
            colors,
            depths,
            texels: vec![],
            zoom: (w as f32 / VISIBLE.0).min(h as f32 / VISIBLE.1) * DISTANCE,
        };
        let (sin_yaw, cos_yaw) = yaw.sin_cos();
        let (sin_pitch, cos_pitch) = pitch.sin_cos();
        let turn = |[x, y, z]: Vec3| {
            let (x, z) = (x * cos_yaw + z * sin_yaw, z * cos_yaw - x * sin_yaw);
            [x, y * cos_pitch - z * sin_pitch, y * sin_pitch + z * cos_pitch]
        };
        for part in parts(self.slim, self.old) {
            let (sin, cos) = (part.swing * walk * 0.5).sin_cos();
            let joint = part.joint();
            let swing = |[x, y, z]: Vec3| {
                let y = y - joint;
                [x, y * cos - z * sin + joint, y * sin + z * cos]
            };
            for (layer, texture) in part.texture.into_iter().enumerate() {
                if layer == 1 && !part.has_layer(self.old) {
                    continue;
                }
                let grow = if layer == 1 { part.layer } else { 0.0 };
                for face in faces(part.size, texture, grow, part.mirrored) {
                    let place = |point: Vec3| {
                        let [x, y, z] = swing(point);
                        turn([x + part.center[0], y + part.center[1] - MIDDLE, z + part.center[2]])
                    };
                    let direction = |vector: Vec3| {
                        let ([x, y, z], [ox, oy, oz]) = (swing(vector), swing([0.0; 3]));
                        turn([x - ox, y - oy, z - oz])
                    };
                    canvas.face(&self.picture, &face, place, direction(face.normal));
                }
            }
        }
        if let Some(cape) = cape.filter(|cape| cape.width() >= 64 && cape.width().is_power_of_two() && cape.width() == cape.height() * 2) {
            // It hangs from the neck, with its outside to the back.
            let (sin, cos) = (0.16 + 0.05 * walk).sin_cos();
            let hang = |[x, y, z]: Vec3| [-x, y * cos + z * sin, y * sin - z * cos];
            for face in faces(CAPE, (0.0, 0.0), 0.0, false) {
                let place = |[x, y, z]: Vec3| {
                    let [x, y, z] = hang([x, y - CAPE[1] / 2.0, z + CAPE[2] / 2.0]);
                    turn([x, y + 24.0 - MIDDLE, z - 2.3])
                };
                canvas.face(cape, &face, place, turn(hang(face.normal)));
            }
        }
        canvas.finish(&mut target);
        BUFFERS.set((canvas.colors, canvas.depths));
        Some(target)
    }
}

/// Colors of a face with its light, line by line. 0 is transparent. Returns the number of columns.
fn texels(picture: &Pixmap, [u, v, w, h]: [f32; 4], light: f32, out: &mut Vec<u32>) -> usize {
    let scale = picture.width() / 64;
    let columns = w.abs() as u32 * scale;
    let left = u.min(u + w) as u32 * scale;
    out.clear();
    for y in 0..h as u32 * scale {
        for x in 0..columns {
            let x = left + if w < 0.0 { columns - 1 - x } else { x };
            let color = picture.pixel(x, v as u32 * scale + y).filter(|color| color.alpha() > 127);
            let shade = |part: u8| (part as f32 * light) as u32;
            out.push(color.map_or(0, |c| 0xFF << 24 | shade(c.red()) << 16 | shade(c.green()) << 8 | shade(c.blue())));
        }
    }
    columns as usize
}

thread_local! {
    static BUFFERS: RefCell<(Vec<u32>, Vec<f32>)> = const { RefCell::new((vec![], vec![])) };
}

struct Canvas {
    width: usize,
    height: usize,
    /// Alpha, red, green, blue.
    colors: Vec<u32>,
    /// Inverse of the distance: 0 is infinitely far.
    depths: Vec<f32>,
    /// Colors of the face being drawn.
    texels: Vec<u32>,
    zoom: f32,
}

impl Canvas {
    fn face(&mut self, picture: &Pixmap, face: &Face, place: impl Fn(Vec3) -> Vec3, normal: Vec3) {
        let sum = |a: Vec3, b: Vec3| [a[0] + b[0], a[1] + b[1], a[2] + b[2]];
        let corners = [
            face.corner,
            sum(face.corner, face.right),
            sum(sum(face.corner, face.right), face.down),
            sum(face.corner, face.down),
        ]
        .map(place);
        // Seen from behind.
        let eye = [-corners[0][0], -corners[0][1], DISTANCE - corners[0][2]];
        if normal[0] * eye[0] + normal[1] * eye[1] + normal[2] * eye[2] <= 0.0 {
            return;
        }
        let light = (0.72 + 0.2 * normal[2].max(0.0) + 0.16 * normal[1] + 0.06 * normal[0]).clamp(0.4, 1.0);
        let points = corners.map(|[x, y, z]| {
            let near = 1.0 / (DISTANCE - z);
            [self.width as f32 / 2.0 + x * near * self.zoom, self.height as f32 / 2.0 - y * near * self.zoom, near]
        });
        let columns = texels(picture, face.texture, light, &mut self.texels);
        if self.texels.iter().all(|color| *color == 0) {
            return;
        }
        let (right, bottom) = (columns as f32, (self.texels.len() / columns) as f32);
        let texture = [(0.0, 0.0), (right, 0.0), (right, bottom), (0.0, bottom)];
        for [a, b, c] in [[0, 1, 2], [0, 2, 3]] {
            self.triangle(columns, [points[a], points[b], points[c]], [texture[a], texture[b], texture[c]]);
        }
    }

    fn triangle(&mut self, columns: usize, points: [Vec3; 3], texture: [(f32, f32); 3]) {
        let [a, b, c] = points;
        let area = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
        if area.abs() < 1e-6 {
            return;
        }
        // Everything is a plane in the picture: a value at the first point, then a step for x and for y.
        let plane = |va: f32, vb: f32, vc: f32| {
            let step_x = ((vb - va) * (c[1] - a[1]) - (vc - va) * (b[1] - a[1])) / area;
            let step_y = ((vc - va) * (b[0] - a[0]) - (vb - va) * (c[0] - a[0])) / area;
            (va - (a[0] - 0.5) * step_x - (a[1] - 0.5) * step_y, step_x, step_y)
        };
        let weights = [plane(1.0, 0.0, 0.0), plane(0.0, 1.0, 0.0), plane(0.0, 0.0, 1.0)];
        let near = plane(a[2], b[2], c[2]);
        let u = plane(texture[0].0 * a[2], texture[1].0 * b[2], texture[2].0 * c[2]);
        let v = plane(texture[0].1 * a[2], texture[1].1 * b[2], texture[2].1 * c[2]);
        let (low, high) = (a[1].min(b[1]).min(c[1]), a[1].max(b[1]).max(c[1]));
        let rows = self.texels.len() / columns;
        for y in low.max(0.0) as usize..(high.ceil().max(0.0) as usize).min(self.height) {
            // Where the three weights are positive on this line.
            let (mut from, mut to) = (0.0f32, self.width as f32);
            for (start, step_x, step_y) in weights {
                let value = start + step_y * y as f32;
                if step_x > 0.0 {
                    from = from.max((-value / step_x).ceil());
                } else if step_x < 0.0 {
                    to = to.min((-value / step_x).floor() + 1.0);
                } else if value < 0.0 {
                    to = 0.0;
                }
            }
            let at = |(start, step_x, step_y): (f32, f32, f32), x: usize| start + step_x * x as f32 + step_y * y as f32;
            let mut x = from as usize;
            let end = to.max(0.0) as usize;
            while x < end {
                // The perspective is computed at both ends of a short piece, which is straight between them.
                let next = (x + PIECE).min(end);
                let (first, last) = (1.0 / at(near, x), 1.0 / at(near, next));
                let (mut tu, mut tv, mut depth) = (at(u, x) * first, at(v, x) * first, at(near, x));
                let length = (next - x) as f32;
                let (step_u, step_v) = ((at(u, next) * last - tu) / length, (at(v, next) * last - tv) / length);
                let line = y * self.width;
                let pixels = self.colors[line + x..line + next].iter_mut().zip(&mut self.depths[line + x..line + next]);
                for (pixel, nearest) in pixels {
                    if depth > *nearest {
                        let color = self.texels[(tv as usize).min(rows - 1) * columns + (tu as usize).min(columns - 1)];
                        if color != 0 {
                            *nearest = depth;
                            *pixel = color;
                        }
                    }
                    tu += step_u;
                    tv += step_v;
                    depth += near.1;
                }
                x = next;
            }
        }
    }

    /// Average of the samples of each pixel.
    fn finish(&self, target: &mut Pixmap) {
        let width = target.width() as usize;
        for (y, line) in target.pixels_mut().chunks_exact_mut(width).enumerate() {
            let samples = &self.colors[y * SAMPLES * self.width..][..SAMPLES * self.width];
            let (top, bottom) = samples.split_at(self.width);
            for ((pixel, top), bottom) in line.iter_mut().zip(top.chunks_exact(SAMPLES)).zip(bottom.chunks_exact(SAMPLES)) {
                let four = [top[0], top[1], bottom[0], bottom[1]];
                if four == [0; 4] {
                    continue;
                }
                // Two parts of the color at a time, with enough space between them for the sums.
                let sum = |shift: u32| four.iter().map(|color| color >> shift & 0x00FF_00FF).sum::<u32>() >> 2 & 0x00FF_00FF;
                let (red_blue, alpha_green) = (sum(0), sum(8));
                let (r, g, b, a) = ((red_blue >> 16) as u8, alpha_green as u8, red_blue as u8, (alpha_green >> 16) as u8);
                *pixel = PremultipliedColorU8::from_rgba(r, g, b, a).unwrap_or(PremultipliedColorU8::TRANSPARENT);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn plain(width: u32, height: u32) -> Pixmap {
        let mut picture = Pixmap::new(width, height).unwrap();
        picture.fill(tiny_skia::Color::from_rgba8(200, 100, 50, 255));
        picture
    }

    #[test]
    fn checks_the_size() {
        assert!(Skin::new(plain(64, 64)).is_ok());
        assert!(Skin::new(plain(64, 32)).unwrap().old);
        assert!(Skin::new(plain(128, 128)).is_ok());
        assert!(Skin::new(plain(100, 64)).is_err());
        assert!(Skin::new(plain(16, 16)).is_err());
    }

    #[test]
    #[ignore = "measure"]
    fn speed() {
        let skin = Skin::new(plain(64, 64)).unwrap();
        let start = std::time::Instant::now();
        for i in 0..200 {
            skin.render(None, 280, 437, 0.45, 0.12, (i as f32 / 10.0).sin()).unwrap();
        }
        println!("{:.2} ms", start.elapsed().as_secs_f32() * 1000.0 / 200.0);
    }

    #[test]
    fn draws_the_character() {
        let picture = Skin::new(plain(64, 64)).unwrap().render(None, 100, 200, 0.4, 0.1, 0.5).unwrap();
        assert_eq!(picture.pixel(50, 100).unwrap().alpha(), 255);
        assert_eq!(picture.pixel(1, 1).unwrap().alpha(), 0);
    }

    #[test]
    fn draws_the_cape() {
        use std::f32::consts::PI;
        let skin = Skin::new(plain(64, 64)).unwrap();
        // The outside is blue and the inside is green, with a red line at the top left of the outside.
        let mut cape = Pixmap::new(64, 32).unwrap();
        for (i, pixel) in cape.pixels_mut().iter_mut().enumerate() {
            let (x, y) = (i % 64, i / 64);
            let (r, g, b) = if x < 4 && y < 8 { (255, 0, 0) } else if x < 11 { (0, 0, 255) } else { (0, 255, 0) };
            *pixel = PremultipliedColorU8::from_rgba(r, g, b, 255).unwrap();
        }
        let color = |yaw: f32, x: u32, y: u32| {
            let pixel = skin.render(Some(&cape), 250, 390, yaw, 0.0, 0.0).unwrap().pixel(x, y).unwrap();
            (pixel.red() > 90, pixel.green() > 90, pixel.blue() > 90)
        };
        assert_eq!(color(PI, 140, 200), (false, false, true));
        assert_eq!(color(PI, 85, 130), (true, false, false));
        let without = skin.render(None, 250, 390, 0.0, 0.0, 0.0).unwrap();
        assert_eq!(skin.render(Some(&cape), 250, 390, 0.0, 0.0, 0.0).unwrap().pixel(125, 150), without.pixel(125, 150));
        let wrong = plain(64, 64);
        assert_eq!(skin.render(Some(&wrong), 250, 390, PI, 0.0, 0.0).unwrap().data(), skin.render(None, 250, 390, PI, 0.0, 0.0).unwrap().data());
    }
}
