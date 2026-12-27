# Husk UI

Small interface library: the screens are XML files, the behavior is in the application (C or C++, see
[husk.h](include/husk.h) and [husk.hpp](include/husk.hpp)).

## 3D scenes

A `<scene>` is an element like the others: it has a size, can be under a button, faded or hidden. Vulkan draws it.

```xml
<scene camera="6 7 14" target="0 4 1" turn="true">
    <model src="ui/scenes/house.json"/>
    <character id="player" src="player" position="0.5 3 5.5" walk="true"/>
    <group position="4 5 0" spin="0 30 0">
        <box texture="chest" pixelated="true"/>
        <sphere position="0 1 0" scale="0.4" color="accent" opacity="0.6"/>
    </group>
</scene>
```

One unit is one block. `x` goes to the right, `y` to the top and `z` towards the viewer.

| Attribute of `<scene>` | Role | Default |
|---|---|---|
| `camera`, `target` | Place of the camera, and what it looks at | `0 1 4`, `0 0 0` |
| `fov` | Height that is seen, in degrees | `45` |
| `light`, `ambient` | Direction of the light, and part that comes from everywhere (0 to 1) | `-0.5 -1 -0.7`, `0.4` |
| `turn` | The mouse turns the camera around the target | `false` |

| Object | Role |
|---|---|
| `<model src>` | A file ending with `.glb` or `.json`, or the name given to `husk_set_model` |
| `<character src>` | A Minecraft character. `src` is the picture of its skin; `walk="true"` moves its arms and legs |
| `<box>`, `<plane>`, `<sphere>` | One unit wide. `texture` is the name of a picture |
| `<group>` | Moves several objects together |

All of them have `position`, `rotation` (degrees), `scale` (one or three numbers), `spin` (degrees per second),
`color`, `opacity` and `hidden`. The objects inside another one follow it. `husk_set`, `husk_add` and the templates
work as for the rest of the interface.

### Models

- **glTF** (`.glb`, exported by Blender or Blockbench): shapes, colors and textures, without animation.
- **Blocks** (`.json`): the layers go from the ground to the sky, their lines from the back to the front.
  The faces are names of pictures, with a color for grass and leaves. `open` is for what does not hide the other
  blocks, and `cross` for plants.

```json
{"blocks": {"g": {"top": "grass_block_top#79C05A", "side": "grass_block_side", "bottom": "dirt"},
            "s": "stone", "w": {"all": "glass", "open": true}, "f": {"cross": "poppy"}},
 "layers": [["ggg", "gsg"],
            ["f..", "..w"]]}
```

The textures of Minecraft cannot be distributed: the application reads them in the installed game, then gives them
with `husk_set_picture`.

### Processor

- A scene is only drawn again when something changes in it. One that moves by itself has 30 images per second, and
  stops when the window is hidden, covered or not focused.
- All the blocks with the same picture are a single mesh, without the faces that nobody sees.
- Vulkan starts with the first scene, on the graphics card of the processor if there is one: the other is for the game.
- Without Vulkan (macOS without MoltenVK, old computers), the processor draws the same picture, but nothing moves by
  itself. `HUSK_3D=software` forces it, for a broken driver.

`python3 tests/native/scene.py` shows a Minecraft scene and measures the processor it uses.

After a change of `src/shaders`, compile them again with `glslc` (the command is in `scene.vert`): the result is in the
repository, so that building Husk does not need it.
