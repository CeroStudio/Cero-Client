//! Scenery made of blocks, described in a small JSON file:
//!
//! {"blocks": {"g": {"top": "grass_top#79C05A", "side": "grass_side", "bottom": "dirt"}, "s": "stone",
//!             "w": {"all": "glass", "open": true}, "f": {"cross": "poppy"}},
//!  "layers": [["ggg", "gsg"], ["f..", "..w"]]}
//!
//! The layers go from the ground to the sky, their lines from the back to the front. A face is the name of a
//! picture, with a color to give it if needed. An open block does not hide the others.
//! Everything that has the same picture is a single mesh, without the faces that nobody sees.

use crate::model::Piece;
use crate::scene::{Mesh, Part, Vertex};
use crate::style::Color;
use glam::{IVec3, Mat4, Vec3};
use serde_json::Value;
use std::collections::BTreeMap;
use std::rc::Rc;

const MAX_BLOCKS: usize = 1_000_000;
/// Light of a corner, from the most enclosed to the freest.
const SHADES: [f32; 4] = [0.45, 0.64, 0.82, 1.0];
/// Direction, then the right and the top of the face.
const SIDES: [(IVec3, IVec3, IVec3, &str); 6] = [
    (IVec3::Z, IVec3::X, IVec3::Y, "side"),
    (IVec3::NEG_Z, IVec3::NEG_X, IVec3::Y, "side"),
    (IVec3::X, IVec3::NEG_Z, IVec3::Y, "side"),
    (IVec3::NEG_X, IVec3::Z, IVec3::Y, "side"),
    (IVec3::Y, IVec3::X, IVec3::NEG_Z, "top"),
    (IVec3::NEG_Y, IVec3::X, IVec3::Z, "bottom"),
];

struct Block {
    /// Number of the look of each side.
    sides: Vec<usize>,
    cross: Option<usize>,
    open: bool,
}

/// A picture and its color.
#[derive(Default)]
struct Look {
    name: String,
    vertices: Vec<Vertex>,
    indices: Vec<u32>,
}

fn look(name: &str, looks: &mut Vec<Look>) -> usize {
    looks.iter().position(|look| look.name == name).unwrap_or_else(|| {
        looks.push(Look { name: name.into(), ..Look::default() });
        looks.len() - 1
    })
}

fn block(value: &Value, looks: &mut Vec<Look>) -> Option<Block> {
    let cross = value["cross"].as_str().map(|name| look(name, looks));
    let mut sides = vec![];
    if cross.is_none() {
        for (.., side) in SIDES {
            let name = value.as_str().or(value[side].as_str()).or(value["all"].as_str())?;
            sides.push(look(name, looks));
        }
    }
    Some(Block { sides, open: cross.is_some() || value["open"] == true, cross })
}

impl Look {
    /// Bottom left, bottom right, top right, top left.
    fn face(&mut self, corners: [Vec3; 4], normal: Vec3, shades: [f32; 4]) {
        let first = self.vertices.len() as u32;
        for ((position, uv), shade) in corners.into_iter().zip([[0.0, 1.0], [1.0, 1.0], [1.0, 0.0], [0.0, 0.0]]).zip(shades) {
            self.vertices.push(Vertex { position: position.to_array(), normal: normal.to_array(), uv, shade });
        }
        // Cut along the lightest diagonal, or the shadow of a corner would change with its direction.
        let order = if shades[0] + shades[2] >= shades[1] + shades[3] { [0, 1, 2, 0, 2, 3] } else { [1, 2, 3, 1, 3, 0] };
        self.indices.extend(order.map(|i| first + i));
    }
}

pub fn parse(json: &[u8]) -> Result<Vec<Piece>, String> {
    let json: Value = serde_json::from_slice(json).map_err(|e| e.to_string())?;
    let (mut looks, mut kinds) = (vec![], BTreeMap::new());
    for (name, value) in json["blocks"].as_object().ok_or("\"blocks\" is missing")? {
        let mut letters = name.chars();
        let (Some(letter), None) = (letters.next(), letters.next()) else { return Err(format!("the name \"{name}\" must have one letter")) };
        kinds.insert(letter, block(value, &mut looks).ok_or_else(|| format!("block \"{name}\": a face has no picture"))?);
    }
    let mut placed = std::collections::HashMap::new();
    let (mut width, mut depth) = (0, 0);
    for (y, layer) in json["layers"].as_array().ok_or("\"layers\" is missing")?.iter().enumerate() {
        for (z, line) in layer.as_array().ok_or("a layer is a list of lines")?.iter().enumerate() {
            for (x, letter) in line.as_str().ok_or("a line is a text")?.chars().enumerate() {
                (width, depth) = (width.max(x + 1), depth.max(z + 1));
                if !matches!(letter, '.' | ' ') {
                    let kind = kinds.get(&letter).ok_or_else(|| format!("unknown block \"{letter}\""))?;
                    placed.insert(IVec3::new(x as i32, y as i32, z as i32), (letter, kind));
                }
            }
            if placed.len() > MAX_BLOCKS {
                return Err("too many blocks".into());
            }
        }
    }
    let solid = |place: IVec3| placed.get(&place).is_some_and(|(_, kind)| !kind.open);
    // Around the center, on the ground.
    let origin = Vec3::new(width as f32 / -2.0 + 0.5, 0.5, depth as f32 / -2.0 + 0.5);
    let mut order: Vec<_> = placed.iter().collect();
    order.sort_by_key(|(place, _)| (place.y, place.z, place.x));
    for (place, (letter, kind)) in order {
        let center = origin + place.as_vec3();
        if let Some(cross) = kind.cross {
            for right in [Vec3::new(0.45, 0.0, 0.45), Vec3::new(0.45, 0.0, -0.45)] {
                let up = Vec3::Y / 2.0;
                // Lit from above, like the ground: a plant has no thickness.
                looks[cross].face([center - right - up, center + right - up, center + right + up, center - right + up], Vec3::Y, [1.0; 4]);
            }
            continue;
        }
        for ((normal, right, up, _), look) in SIDES.into_iter().zip(&kind.sides) {
            let front = place + normal;
            if solid(front) || placed.get(&front).is_some_and(|(other, _)| other == letter) {
                continue;
            }
            let corners = [(-1, -1), (1, -1), (1, 1), (-1, 1)];
            let shades = corners.map(|(x, y)| {
                let (a, b) = (solid(front + right * x), solid(front + up * y));
                let near = a as usize + b as usize + solid(front + right * x + up * y) as usize;
                SHADES[if a && b { 0 } else { 3 - near }]
            });
            let corners = corners.map(|(x, y)| center + (normal + right * x + up * y).as_vec3() / 2.0);
            looks[*look].face(corners, normal.as_vec3(), shades);
        }
    }
    looks.into_iter().filter(|look| !look.indices.is_empty()).map(|look| {
        let (name, color) = match look.name.split_once('#') {
            Some((name, color)) => (name, Color::parse(&format!("#{color}")).ok_or_else(|| format!("invalid color \"{color}\""))?),
            None => (look.name.as_str(), Color { r: 1.0, g: 1.0, b: 1.0, a: 1.0 }),
        };
        let mesh = Rc::new(Mesh { vertices: look.vertices, indices: look.indices });
        Ok(Piece { picture: Some(name.into()), part: Part { mesh, texture: None, color, pixelated: true, transform: Mat4::IDENTITY } })
    }).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn faces(layers: &str) -> Vec<(String, usize)> {
        let json = format!(r##"{{"blocks": {{"s": "stone", "g": {{"all": "glass", "open": true}}, "f": {{"cross": "flower#FF0000"}}}}, "layers": {layers}}}"##);
        parse(json.as_bytes()).unwrap().iter().map(|piece| (piece.picture.clone().unwrap(), piece.part.mesh.indices.len() / 6)).collect()
    }

    #[test]
    fn hides_what_nobody_sees() {
        let stone = |faces| vec![("stone".to_string(), faces)];
        assert_eq!(faces(r#"[["s"]]"#), stone(6));
        assert_eq!(faces(r#"[["ss"]]"#), stone(10));
        assert_eq!(faces(r#"[["sss","sss","sss"],["sss","sss","sss"],["sss","sss","sss"]]"#), stone(54));
        // The glass shows the stone, not the inside of the glass.
        let mut both = faces(r#"[["sgg"]]"#);
        both.sort();
        assert_eq!(both, [("glass".to_string(), 9), ("stone".to_string(), 6)]);
        assert_eq!(faces(r#"[["f"]]"#), [("flower".to_string(), 2)]);
    }

    #[test]
    fn corners_are_darker() {
        let json = r#"{"blocks": {"s": "stone"}, "layers": [["ss"], ["s."]]}"#;
        let shades: Vec<f32> = parse(json.as_bytes()).unwrap()[0].part.mesh.vertices.iter().map(|v| v.shade).collect();
        assert!(shades.contains(&1.0) && shades.contains(&SHADES[2]));
    }

    #[test]
    fn the_front_is_outside() {
        for piece in parse(br#"{"blocks": {"s": "stone"}, "layers": [["s"]]}"#).unwrap() {
            for t in piece.part.mesh.indices.chunks_exact(3) {
                let [a, b, c] = [t[0], t[1], t[2]].map(|i| piece.part.mesh.vertices[i as usize]);
                let side = (Vec3::from(b.position) - Vec3::from(a.position)).cross(Vec3::from(c.position) - Vec3::from(a.position));
                assert!(side.dot(Vec3::from(a.normal)) > 0.0);
            }
        }
    }

    #[test]
    fn mistakes_are_explained() {
        for json in ["", "{}", r#"{"blocks": {"ab": "x"}, "layers": []}"#, r#"{"blocks": {"a": {"top": "x"}}, "layers": []}"#,
                     r#"{"blocks": {}, "layers": [["a"]]}"#, r##"{"blocks": {"a": "x#zz"}, "layers": [["a"]]}"##] {
            assert!(parse(json.as_bytes()).is_err(), "{json}");
        }
    }
}
