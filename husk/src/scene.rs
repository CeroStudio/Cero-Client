//! 3D scenes: what the elements of a <scene> are, and how to show them. Vulkan draws them,
//! or the processor on the computers that do not have it.

use crate::software;
use crate::style::{Attrs, Color};
use crate::vulkan::Vulkan;
use glam::camera::rh;
use glam::{EulerRot, Mat3, Mat4, Quat, Vec3};
use std::f32::consts::{PI, TAU};
use std::rc::Rc;
use tiny_skia::Pixmap;

/// Nothing is drawn closer to the camera.
pub const NEAR: f32 = 0.05;
/// Speed of the legs.
const WALK: f32 = 3.4;
/// The camera never goes over the top, in radians.
const MAX_ELEVATION: f32 = 1.55;

#[repr(C)]
#[derive(Clone, Copy, Debug)]
pub struct Vertex {
    pub position: [f32; 3],
    pub normal: [f32; 3],
    pub uv: [f32; 2],
    /// 1, or less in a corner that the light hardly reaches.
    pub shade: f32,
}

/// Triangles, whose front is counterclockwise.
pub struct Mesh {
    pub vertices: Vec<Vertex>,
    pub indices: Vec<u32>,
}

pub struct Texture {
    pub pixels: Rc<Pixmap>,
    /// Something is seen through it. A pixel that is not there at all does not count.
    pub see_through: bool,
}

impl Texture {
    pub fn new(pixels: Rc<Pixmap>) -> Texture {
        let see_through = pixels.pixels().iter().any(|pixel| (1..255).contains(&pixel.alpha()));
        Texture { pixels, see_through }
    }
}

/// A part of a model, with one material.
#[derive(Clone)]
pub struct Part {
    pub mesh: Rc<Mesh>,
    pub texture: Option<Rc<Texture>>,
    pub color: Color,
    pub pixelated: bool,
    pub transform: Mat4,
}

/// Everything needed to draw a picture of a scene. The parts are in the order to draw them.
pub struct Shot {
    /// To the picture: x to the right, y to the top, and a depth of 1 for the closest.
    pub view: Mat4,
    /// Towards the light. Its length is its strength: what is missing to 1 comes from everywhere.
    pub light: Vec3,
    pub parts: Vec<Part>,
}

impl Part {
    pub fn see_through(&self) -> bool {
        self.color.a < 1.0 || self.texture.as_ref().is_some_and(|texture| texture.see_through)
    }

    /// Already multiplied by its opacity.
    pub fn ink(&self) -> [f32; 4] {
        let Color { r, g, b, a } = self.color;
        [r * a, g * a, b * a, a].map(|part| part.clamp(0.0, 1.0))
    }

    /// Turns the normals. They stay perpendicular when an object is stretched, and are inverted
    /// with the sides of the triangles in a mirror.
    pub fn turn(&self) -> Mat3 {
        let Mat3 { x_axis: x, y_axis: y, z_axis: z } = Mat3::from_mat4(self.transform);
        Mat3::from_cols(y.cross(z), z.cross(x), x.cross(y))
    }
}

impl Shot {
    /// What is transparent comes after the rest, the farthest first.
    pub fn new(view: Mat4, light: Vec3, mut parts: Vec<Part>) -> Shot {
        let distance = |part: &Part| (view * part.transform.w_axis).w;
        parts.sort_by(|a, b| {
            let far = if a.see_through() { distance(b).total_cmp(&distance(a)) } else { std::cmp::Ordering::Equal };
            a.see_through().cmp(&b.see_through()).then(far)
        });
        Shot { view, light, parts }
    }
}

// --- Attributes ---

fn attr<'a>(attrs: &'a Attrs, name: &str) -> Option<&'a str> {
    attrs.iter().find(|(key, _)| key == name).map(|(_, value)| value.as_str())
}

fn number(attrs: &Attrs, name: &str, default: f32) -> Result<f32, String> {
    let Some(value) = attr(attrs, name) else { return Ok(default) };
    value.parse().ok().filter(|n: &f32| n.is_finite()).ok_or_else(|| format!("invalid {name}: \"{value}\""))
}

fn vector(attrs: &Attrs, name: &str, default: Vec3) -> Result<Vec3, String> {
    let Some(value) = attr(attrs, name) else { return Ok(default) };
    let numbers: Option<Vec<f32>> = value.split_whitespace().map(|n| n.parse().ok().filter(|n: &f32| n.is_finite())).collect();
    match numbers.as_deref() {
        Some([x, y, z]) => Ok(Vec3::new(*x, *y, *z)),
        Some([all]) if name == "scale" => Ok(Vec3::splat(*all)),
        _ => Err(format!("invalid {name}: \"{value}\"")),
    }
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Shape {
    Group,
    Model,
    Box,
    Plane,
    Sphere,
    /// The player, with a skin.
    Character,
}

/// Place of an object in its parent.
pub struct Object {
    position: Vec3,
    rotation: Vec3,
    scale: Vec3,
    /// Degrees per second.
    spin: Vec3,
    spun: Vec3,
    /// Only for a character.
    walks: bool,
    walk: f32,
}

impl Object {
    pub fn new(attrs: &Attrs) -> Result<Object, String> {
        Ok(Object {
            position: vector(attrs, "position", Vec3::ZERO)?,
            rotation: vector(attrs, "rotation", Vec3::ZERO)?,
            scale: vector(attrs, "scale", Vec3::ONE)?,
            spin: vector(attrs, "spin", Vec3::ZERO)?,
            spun: Vec3::ZERO,
            walks: attr(attrs, "walk") == Some("true"),
            walk: 0.0,
        })
    }

    /// After a change of the attributes, an object that turns does not jump.
    pub fn update(&mut self, attrs: &Attrs) -> Result<(), String> {
        *self = Object { spun: self.spun, walk: self.walk, ..Object::new(attrs)? };
        Ok(())
    }

    pub fn moves(&self) -> bool {
        self.spin != Vec3::ZERO || self.walks
    }

    /// Between -1 and 1.
    pub fn step(&self) -> f32 {
        if self.walks { self.walk.sin() } else { 0.0 }
    }

    pub fn advance(&mut self, seconds: f32) {
        self.spun = (self.spun + self.spin * seconds) % 360.0;
        self.walk = (self.walk + seconds * WALK) % TAU;
    }

    pub fn transform(&self) -> Mat4 {
        let [x, y, z] = (self.rotation + self.spun).to_array().map(f32::to_radians);
        Mat4::from_scale_rotation_translation(self.scale, Quat::from_euler(EulerRot::YXZ, y, x, z), self.position)
    }
}

/// Camera and light of a scene.
pub struct Scene {
    target: Vec3,
    distance: f32,
    /// Around the target, in radians.
    azimuth: f32,
    elevation: f32,
    fov: f32,
    light: Vec3,
    /// The last picture, and whether something changed since.
    pub drawn: Option<Pixmap>,
    pub stale: bool,
}

impl Scene {
    pub const ATTRIBUTES: [&'static str; 6] = ["camera", "target", "fov", "light", "ambient", "turn"];

    pub fn new(attrs: &Attrs) -> Result<Scene, String> {
        let target = vector(attrs, "target", Vec3::ZERO)?;
        let offset = vector(attrs, "camera", Vec3::new(0.0, 1.0, 4.0))? - target;
        let distance = offset.length();
        if distance < NEAR {
            return Err("the camera and its target are at the same place".into());
        }
        let fov = number(attrs, "fov", 45.0)?;
        if !(1.0..=170.0).contains(&fov) {
            return Err(format!("invalid fov: \"{fov}\""));
        }
        let ambient = number(attrs, "ambient", 0.4)?.clamp(0.0, 1.0);
        let light = -vector(attrs, "light", Vec3::new(-0.5, -1.0, -0.7))?.normalize_or_zero() * (1.0 - ambient);
        Ok(Scene {
            target,
            distance,
            azimuth: offset.x.atan2(offset.z),
            elevation: (offset.y / distance).clamp(-1.0, 1.0).asin().clamp(-MAX_ELEVATION, MAX_ELEVATION),
            fov: fov.to_radians(),
            light,
            drawn: None,
            stale: true,
        })
    }

    /// The player keeps the point of view that they chose, unless the camera itself changes.
    pub fn update(&mut self, attrs: &Attrs, changed: &str) -> Result<(), String> {
        let mut scene = Scene::new(attrs)?;
        if !matches!(changed, "camera" | "target") {
            (scene.azimuth, scene.elevation) = (self.azimuth, self.elevation);
        }
        scene.drawn = self.drawn.take();
        *self = scene;
        Ok(())
    }

    /// The scene follows the mouse.
    pub fn turn(&mut self, right: f32, down: f32) {
        self.azimuth = (self.azimuth - right) % TAU;
        self.elevation = (self.elevation + down).clamp(-MAX_ELEVATION, MAX_ELEVATION);
        self.stale = true;
    }

    pub fn shot(&self, width: u32, height: u32, parts: Vec<Part>) -> Shot {
        let ((sin, cos), (up, flat)) = (self.azimuth.sin_cos(), self.elevation.sin_cos());
        let eye = self.target + Vec3::new(sin * flat, up, cos * flat) * self.distance;
        let lens = rh::proj::directx::perspective_infinite_reverse(self.fov, width as f32 / height as f32, NEAR);
        Shot::new(lens * rh::view::look_at_mat4(eye, self.target, Vec3::Y), self.light, parts)
    }
}

// --- Shapes, one unit wide ---

/// `right` and `up` are the sides of a square seen from its front.
fn square(mesh: &mut Mesh, center: Vec3, right: Vec3, up: Vec3) {
    let first = mesh.vertices.len() as u32;
    let normal = right.cross(up).to_array();
    for (u, v) in [(0.0, 1.0), (1.0, 1.0), (1.0, 0.0), (0.0, 0.0)] {
        let position = (center + right * (u - 0.5) + up * (0.5 - v)).to_array();
        mesh.vertices.push(Vertex { position, normal, uv: [u, v], shade: 1.0 });
    }
    mesh.indices.extend([0, 1, 2, 0, 2, 3].map(|i| first + i));
}

fn cube() -> Mesh {
    let mut mesh = Mesh { vertices: vec![], indices: vec![] };
    for right in [Vec3::X, Vec3::Z, Vec3::NEG_X, Vec3::NEG_Z] {
        square(&mut mesh, right.cross(Vec3::Y) / 2.0, right, Vec3::Y);
    }
    square(&mut mesh, Vec3::Y / 2.0, Vec3::X, Vec3::NEG_Z);
    square(&mut mesh, Vec3::NEG_Y / 2.0, Vec3::X, Vec3::Z);
    mesh
}

/// On the ground.
fn plane() -> Mesh {
    let mut mesh = Mesh { vertices: vec![], indices: vec![] };
    square(&mut mesh, Vec3::ZERO, Vec3::X, Vec3::NEG_Z);
    mesh
}

fn sphere() -> Mesh {
    const TURNS: u32 = 48;
    const RINGS: u32 = 24;
    let mut mesh = Mesh { vertices: vec![], indices: vec![] };
    for ring in 0..=RINGS {
        for turn in 0..=TURNS {
            let (u, v) = (turn as f32 / TURNS as f32, ring as f32 / RINGS as f32);
            let ((sin, cos), (flat, up)) = ((u * TAU).sin_cos(), (v * PI).sin_cos());
            let normal = Vec3::new(sin * flat, up, cos * flat);
            mesh.vertices.push(Vertex { position: (normal / 2.0).to_array(), normal: normal.to_array(), uv: [u, v], shade: 1.0 });
            if ring < RINGS && turn < TURNS {
                let (a, b) = (ring * (TURNS + 1) + turn, (ring + 1) * (TURNS + 1) + turn);
                mesh.indices.extend([a, b, b + 1, a, b + 1, a + 1]);
            }
        }
    }
    mesh
}

// --- Drawing ---

enum Renderer {
    Vulkan(Box<Vulkan>),
    Software,
}

/// Shared by all the scenes.
pub struct Stage {
    cube: Rc<Mesh>,
    plane: Rc<Mesh>,
    sphere: Rc<Mesh>,
    /// Chosen for the first scene: an interface without any does not wake the graphics card.
    renderer: Option<Renderer>,
    /// For the log.
    pub messages: Vec<String>,
}

impl Stage {
    pub fn new() -> Stage {
        Stage { cube: Rc::new(cube()), plane: Rc::new(plane()), sphere: Rc::new(sphere()), renderer: None, messages: vec![] }
    }

    pub fn shape(&self, shape: Shape) -> Option<Rc<Mesh>> {
        match shape {
            Shape::Box => Some(self.cube.clone()),
            Shape::Plane => Some(self.plane.clone()),
            Shape::Sphere => Some(self.sphere.clone()),
            _ => None,
        }
    }

    /// An animation drawn by the processor would use too much of it: without Vulkan, nothing moves by itself.
    pub fn animates(&self) -> bool {
        !matches!(self.renderer, Some(Renderer::Software))
    }

    /// Draws in the previous picture if it has the right size.
    pub fn draw(&mut self, shot: &Shot, width: u32, height: u32, previous: Option<Pixmap>) -> Option<Pixmap> {
        if self.renderer.is_none() {
            // To compare both, or for a broken driver.
            let refused = std::env::var_os("HUSK_3D").is_some_and(|value| value == "software");
            let opened = if refused { Err("not wanted".to_string()) } else { Vulkan::new() };
            self.renderer = Some(match opened {
                Ok(vulkan) => {
                    self.messages.push(format!("3D drawn by Vulkan on {}", vulkan.name));
                    Renderer::Vulkan(Box::new(vulkan))
                }
                Err(reason) => self.without_vulkan(&reason),
            });
        }
        if let Some(Renderer::Vulkan(vulkan)) = &mut self.renderer {
            match vulkan.draw(shot, width, height) {
                Ok(pixels) => {
                    let same = previous.filter(|previous| (previous.width(), previous.height()) == (width, height));
                    let mut picture = same.or_else(|| Pixmap::new(width, height))?;
                    picture.pixels_mut().copy_from_slice(pixels);
                    return Some(picture);
                }
                // The graphics card can be removed, or its driver updated.
                Err(reason) => self.renderer = Some(self.without_vulkan(&reason)),
            }
        }
        software::draw(shot, width, height)
    }

    fn without_vulkan(&mut self, reason: &str) -> Renderer {
        self.messages.push(format!("3D drawn by the processor, without Vulkan: {reason}"));
        Renderer::Software
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn attrs(list: &[(&str, &str)]) -> Attrs {
        list.iter().map(|(name, value)| (name.to_string(), value.to_string())).collect()
    }

    fn part(mesh: Mesh, color: &str, transform: Mat4) -> Part {
        Part { mesh: Rc::new(mesh), texture: None, color: Color::parse(color).unwrap(), pixelated: false, transform }
    }

    /// A bit of everything: textures, transparency, a mirror, a stretched object and something behind the camera.
    fn shot() -> Shot {
        let mut picture = Pixmap::new(4, 4).unwrap();
        for (i, pixel) in picture.pixels_mut().iter_mut().enumerate() {
            let (r, g, b, a) = if i == 5 { (0, 0, 0, 0) } else if (i + i / 4) % 2 == 0 { (230, 120, 40, 255) } else { (40, 90, 200, 255) };
            *pixel = tiny_skia::ColorU8::from_rgba(r, g, b, a).premultiply();
        }
        let texture = Some(Rc::new(Texture::new(Rc::new(picture))));
        let at = |x, y, z| Mat4::from_translation(Vec3::new(x, y, z));
        let parts = vec![
            part(cube(), "#30C06080", at(0.9, 0.1, 0.9)),
            part(plane(), "#808080", at(0.0, -0.5, 0.0) * Mat4::from_scale(Vec3::splat(30.0))),
            Part { texture: texture.clone(), pixelated: true, ..part(cube(), "#FFFFFF", at(-0.9, 0.0, 0.0) * Mat4::from_rotation_y(0.6)) },
            Part { texture, ..part(cube(), "#FFFFFF", at(-0.6, 1.2, -0.5) * Mat4::from_scale(Vec3::new(-1.0, 1.0, 1.0))) },
            part(sphere(), "#D04040", at(0.8, 0.2, -0.4) * Mat4::from_scale(Vec3::new(1.0, 1.4, 1.0))),
        ];
        Scene::new(&attrs(&[("camera", "1 1.6 3.5")])).unwrap().shot(320, 200, parts)
    }

    #[test]
    fn refuses_mistakes() {
        for (name, value) in [("camera", "1 2"), ("camera", "0 0 0"), ("fov", "0"), ("light", "a b c"), ("ambient", "NaN")] {
            assert!(Scene::new(&attrs(&[(name, value)])).is_err(), "{name}");
        }
        assert!(Object::new(&attrs(&[("position", "2")])).is_err());
        assert!(Object::new(&attrs(&[("scale", "2")])).is_ok());
    }

    #[test]
    fn the_front_of_the_shapes_is_outside() {
        for mesh in [cube(), sphere()] {
            for [a, b, c] in mesh.indices.chunks_exact(3).map(|t| [t[0], t[1], t[2]].map(|i| Vec3::from(mesh.vertices[i as usize].position))) {
                assert!((b - a).cross(c - a).dot(a + b + c) > -1e-6);
            }
            assert!(mesh.vertices.iter().all(|v| Vec3::from(v.position).dot(Vec3::from(v.normal)) > 0.0));
        }
    }

    #[test]
    fn the_processor_draws() {
        let picture = software::draw(&shot(), 320, 200).unwrap();
        if let Some(folder) = std::env::var_os("HUSK_PICTURES") {
            picture.save_png(std::path::Path::new(&folder).join("software.png")).unwrap();
        }
        assert_eq!(picture.pixel(5, 5).unwrap().alpha(), 0);
        assert_eq!(picture.pixel(160, 190).unwrap().alpha(), 255);
    }

    fn picture(pixels: &[tiny_skia::PremultipliedColorU8], width: u32) -> Pixmap {
        let mut picture = Pixmap::new(width, pixels.len() as u32 / width).unwrap();
        picture.pixels_mut().copy_from_slice(pixels);
        picture
    }

    /// Without Vulkan on the computer, there is nothing to compare.
    #[test]
    fn vulkan_draws_the_same_picture() {
        let mut vulkan = match Vulkan::new() {
            Ok(vulkan) => vulkan,
            Err(reason) => return println!("skipped: {reason}"),
        };
        let shot = shot();
        let (ours, theirs) = (software::draw(&shot, 320, 200).unwrap(), picture(vulkan.draw(&shot, 320, 200).unwrap(), 320));
        if let Some(folder) = std::env::var_os("HUSK_PICTURES") {
            theirs.save_png(std::path::Path::new(&folder).join("vulkan.png")).unwrap();
        }
        // The edges are not smoothed in the same way.
        let different = ours.data().chunks(4).zip(theirs.data().chunks(4)).filter(|(a, b)| a.iter().zip(*b).any(|(a, b)| a.abs_diff(*b) > 24)).count();
        assert!(different < 320 * 200 / 50, "{different} pixels");
        // Another size, then what no longer exists is forgotten.
        assert_eq!(vulkan.draw(&shot, 64, 500).unwrap().len(), 64 * 500);
        drop(shot);
        vulkan.draw(&Shot::new(Mat4::IDENTITY, Vec3::ZERO, vec![]), 64, 64).unwrap();
        assert_eq!(vulkan.kept(), (0, 1));
    }

    #[test]
    #[ignore = "measure"]
    fn speed() {
        let (shot, start) = (shot(), std::time::Instant::now());
        let mut vulkan = Vulkan::new().unwrap();
        println!("opening: {:?} on {}", start.elapsed(), vulkan.name);
        vulkan.draw(&shot, 800, 540).unwrap();
        println!("first picture: {:?}", start.elapsed());
        let measure = |name: &str, draw: &mut dyn FnMut()| {
            let start = std::time::Instant::now();
            (0..50).for_each(|_| draw());
            println!("{name}: {:?}", start.elapsed() / 50);
        };
        measure("vulkan", &mut || assert!(!vulkan.draw(&shot, 800, 540).unwrap().is_empty()));
        measure("software", &mut || drop(software::draw(&shot, 800, 540).unwrap()));
    }
}
