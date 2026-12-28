#!/usr/bin/env python3
"""Makes the cape of CeroClient from the logo: the texture for the game, and its back for the launcher.

    python3 tools/cape.py        needs Pillow
"""
import os

from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SCALE = 16  # pixels for one of the 64 x 32 of the game
COLOR = (24, 17, 34, 255)
LOGO = 6 * SCALE

logo = Image.open(os.path.join(ROOT, "assets", "logo.png")).convert("RGBA")
logo = logo.crop(logo.getbbox())
logo = logo.resize((round(LOGO * logo.width / logo.height), LOGO), Image.LANCZOS)

# Outside of the cape, 10 x 16 pixels of the game at 1, 1. The rest is plain.
back = Image.new("RGBA", (10 * SCALE, 16 * SCALE), COLOR)
back.alpha_composite(logo, ((back.width - logo.width) // 2, 4 * SCALE))
cape = Image.new("RGBA", (64 * SCALE, 32 * SCALE), COLOR)
cape.paste(back, (SCALE, SCALE))

cape.quantize(256).save(os.path.join(ROOT, "agent", "src", "main", "resources", "cero", "capes", "ceroclient.png"), optimize=True)
back.save(os.path.join(ROOT, "assets", "ui", "img", "cape-ceroclient.png"), optimize=True)
