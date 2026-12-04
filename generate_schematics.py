#!/usr/bin/env python3
"""
Clasher Events v3.0.0 — Pro PvP Server Architecture & Multi-Arena Schematic Generator
=====================================================================================
Generates 54 zero-dependency GZIP Sponge Schematic v2 (.schem) structures + arenas.yml:
  - 3 Flagship Pro Hubs:
      1. lobby.schem            (124x64x124) — Imperial PvP Citadel Hub, 4 Elevated Hero NPC Pedestals,
                                               Dedicated Hologram Alcoves, Monumental Sword Gate,
                                               Botanical Gardens & Verified 44-Jump Sky Parkour
      2. tournament-lobby.schem (116x56x116) — Grand Esports Championship Hall, Trophy Stage,
                                               4 Squad Lounges & VIP Spectator Mezzanine
      3. winner-podium.schem    (96x52x96)   — Royal Olympic Championship Stage (#1/#2/#3 Podiums),
                                               Golden Triumph Arch & Curved Crowd Amphitheater
  - 27 Grand Main / FFA Arenas (3 visually distinct pro arenas for EVERY SINGLE mode!):
      * NethPot (3):         Obsidian Cathedral, Crimson Basalt Fortress, Soulflame Sanctum
      * Axe & Shield (3):    Ironkeep Bastion, Valhalla Mead Hall, Frosthold Citadel
      * Build UHC (3):       Emerald Meadow, Sunburst Oasis, Nordic Pine Basin
      * Sword (3):           Grand Colosseum, Imperial Sakura Dojo, Olympus Marble Temple
      * UHC (3):             Alpine Timber Valley, Golden Savanna Canyon, Jungle Temple Ruins
      * Crystal Flat (3):    End Rift Sanctum, Obsidian Monolith Ring, Amethyst Astral Dome
      * SMP (3):             Royal Citadel Plaza, Grand Harbor Courtyard, Copper Steampunk Foundry
      * Diamond Pot (3):     Atlantis Palace, Crystal Glacier Hall, Neon Prism Arena
      * Crystal Terrain (3): Emerald Bedrock Pit, Red Mesa Bedrock Pit, Arctic Tundra Bedrock Pit
  - 24 Dedicated 1v1 Duel Arenas (3 distinct spacious 76x40x76 pro 1v1 arenas per kit!):
      * 3 matching pro themes for each of the 8 duel kits (54-block diameter flat combat floor!)

Strict Pro-PvP Quality & Anti-Bug Guarantees (Verified Mathematically Before Writing):
  - ZERO holes, ZERO lava/water hazards, ZERO tripping clutter, ZERO mid-arena obstruction
    pillars anywhere inside the playable combat floor of EVERY arena!
  - Generous pro-server combat space: 88-block diameter (r=44) on Main/FFA arenas,
    54-block diameter (r=27) on 1v1 Duel arenas, 15-block solid diggable earth over Bedrock
    on all 3 Crystal Terrain pits!
  - ZERO slippery ice on any walkable combat floor!
  - ZERO overlapping 3D bounding boxes across all 54 hubs & arenas in clasher_events!
"""

from __future__ import annotations

import gzip
import io
import math
import os
import struct
from dataclasses import dataclass
from typing import Callable

ROOT = os.path.dirname(os.path.abspath(__file__))
OUT_DIRS = [
    os.path.join(ROOT, "schematics"),
    os.path.join(ROOT, "src", "main", "resources", "schematics"),
]
ARENAS_YML = os.path.join(ROOT, "src", "main", "resources", "arenas.yml")
DATA_VERSION = 4325  # Minecraft 1.21.5+ / Paper 26.2

FORBIDDEN_FLOOR_BLOCKS = {
    "minecraft:air",
    "minecraft:lava",
    "minecraft:water",
    "minecraft:ice",
    "minecraft:packed_ice",
    "minecraft:blue_ice",
    "minecraft:frosted_ice",
    "minecraft:magma_block",
    "minecraft:campfire",
    "minecraft:soul_campfire",
    "minecraft:fire",
    "minecraft:soul_fire",
    "minecraft:cactus",
    "minecraft:cobweb",
}


# ---------------------------------------------------------------------------
# Deterministic Noise & Smooth Tonal Texturing
# ---------------------------------------------------------------------------

def _hash2(ix: int, iz: int, seed: int) -> float:
    n = (ix * 374761393 + iz * 668265263 + seed * 1442695041) & 0xFFFFFFFF
    n = ((n ^ (n >> 13)) * 1274126177) & 0xFFFFFFFF
    n = n ^ (n >> 16)
    return n / 4294967295.0


def value_noise2(x: float, z: float, seed: int = 0) -> float:
    ix, iz = math.floor(x), math.floor(z)
    fx, fz = x - ix, z - iz
    u = fx * fx * (3.0 - 2.0 * fx)
    v = fz * fz * (3.0 - 2.0 * fz)
    a = _hash2(ix, iz, seed)
    b = _hash2(ix + 1, iz, seed)
    c = _hash2(ix, iz + 1, seed)
    d = _hash2(ix + 1, iz + 1, seed)
    return (a * (1.0 - u) + b * u) * (1.0 - v) + (c * (1.0 - u) + d * u) * v


def fbm2(x: float, z: float, seed: int = 0, octaves: int = 3) -> float:
    total = 0.0
    amp = 0.5
    freq = 1.0
    norm = 0.0
    for i in range(octaves):
        total += value_noise2(x * freq, z * freq, seed + i * 31) * amp
        norm += amp
        amp *= 0.5
        freq *= 2.0
    return total / norm


def pick_gradient(palette: list[str], x: int, y: int, z: int, seed: int = 0) -> str:
    if len(palette) == 1:
        return palette[0]
    n = value_noise2(x * 0.21 + y * 0.13, z * 0.21 - y * 0.09, seed)
    idx = min(len(palette) - 1, max(0, int(n * len(palette))))
    return palette[idx]


# ---------------------------------------------------------------------------
# Pure-Python Sponge Schematic v2 Writer (Zero Dependencies)
# ---------------------------------------------------------------------------

def _write_str(buf: io.BytesIO, text: str) -> None:
    raw = text.encode("utf-8")
    buf.write(struct.pack(">H", len(raw)))
    buf.write(raw)


def _tag_int(buf: io.BytesIO, name: str, val: int) -> None:
    buf.write(b"\x03")
    _write_str(buf, name)
    buf.write(struct.pack(">i", val))


def _tag_short(buf: io.BytesIO, name: str, val: int) -> None:
    buf.write(b"\x02")
    _write_str(buf, name)
    buf.write(struct.pack(">h", val))


def _tag_byte_array(buf: io.BytesIO, name: str, data: bytes) -> None:
    buf.write(b"\x07")
    _write_str(buf, name)
    buf.write(struct.pack(">i", len(data)))
    buf.write(data)


def _tag_int_array(buf: io.BytesIO, name: str, vals: list[int]) -> None:
    buf.write(b"\x0b")
    _write_str(buf, name)
    buf.write(struct.pack(">i", len(vals)))
    for v in vals:
        buf.write(struct.pack(">i", v))


def _encode_varints(arr: list[int]) -> bytes:
    out = bytearray()
    for v in arr:
        while True:
            b = v & 0x7F
            v >>= 7
            if v:
                out.append(b | 0x80)
            else:
                out.append(b)
                break
    return bytes(out)


def _norm_block(block: str) -> str:
    return block if ":" in block else f"minecraft:{block}"


class VoxelCanvas:
    """High-speed 3D architectural voxel builder with clean relative coordinates."""

    def __init__(self, width: int, height: int, length: int, y_origin: int = 0):
        self.w = width
        self.h = height
        self.l = length
        self.cx = width // 2
        self.cz = length // 2
        self.y_origin = y_origin
        self.palette: dict[str, int] = {"minecraft:air": 0}
        self.rev_palette: list[str] = ["minecraft:air"]
        self.blocks: list[int] = [0] * (width * height * length)

    def _pid(self, block: str) -> int:
        key = _norm_block(block)
        pid = self.palette.get(key)
        if pid is None:
            pid = len(self.rev_palette)
            self.palette[key] = pid
            self.rev_palette.append(key)
        return pid

    def rel_put(self, dx: int, dy: int, dz: int, block: str) -> None:
        x = self.cx + dx
        y = self.y_origin + dy
        z = self.cz + dz
        if 0 <= x < self.w and 0 <= y < self.h and 0 <= z < self.l:
            self.blocks[(y * self.l + z) * self.w + x] = self._pid(block)

    def rel_get(self, dx: int, dy: int, dz: int) -> str:
        x = self.cx + dx
        y = self.y_origin + dy
        z = self.cz + dz
        if 0 <= x < self.w and 0 <= y < self.h and 0 <= z < self.l:
            return self.rev_palette[self.blocks[(y * self.l + z) * self.w + x]]
        return "minecraft:air"

    def fill_box(self, x1: int, y1: int, z1: int, x2: int, y2: int, z2: int, block: str | list[str], seed: int = 0) -> None:
        lx, hx = (x1, x2) if x1 <= x2 else (x2, x1)
        ly, hy = (y1, y2) if y1 <= y2 else (y2, y1)
        lz, hz = (z1, z2) if z1 <= z2 else (z2, z1)
        is_list = isinstance(block, list)
        pid = 0 if is_list else self._pid(block)
        for y in range(ly, hy + 1):
            ay = self.y_origin + y
            if not (0 <= ay < self.h):
                continue
            y_off = ay * self.l
            for z in range(lz, hz + 1):
                az = self.cz + z
                if not (0 <= az < self.l):
                    continue
                row = (y_off + az) * self.w
                for x in range(lx, hx + 1):
                    ax = self.cx + x
                    if 0 <= ax < self.w:
                        self.blocks[row + ax] = self._pid(pick_gradient(block, x, y, z, seed)) if is_list else pid

    def disk(self, r_out: float, dy: int, block: str | list[str], r_in: float = -1.0, seed: int = 0) -> None:
        ay = self.y_origin + dy
        if not (0 <= ay < self.h):
            return
        ir = int(math.ceil(r_out))
        r_out_sq = r_out * r_out
        r_in_sq = r_in * r_in if r_in >= 0 else -1.0
        is_list = isinstance(block, list)
        pid = 0 if is_list else self._pid(block)
        y_off = ay * self.l
        for dz in range(-ir, ir + 1):
            az = self.cz + dz
            if not (0 <= az < self.l):
                continue
            row = (y_off + az) * self.w
            dz2 = dz * dz
            for dx in range(-ir, ir + 1):
                d2 = dx * dx + dz2
                if d2 <= r_out_sq and (r_in < 0 or d2 >= r_in_sq):
                    ax = self.cx + dx
                    if 0 <= ax < self.w:
                        self.blocks[row + ax] = self._pid(pick_gradient(block, dx, dy, dz, seed)) if is_list else pid

    def clear_cylinder(self, cx: int, cz: int, y1: int, y2: int, r: float) -> None:
        ir = int(math.ceil(r))
        r2 = r * r
        for y in range(y1, y2 + 1):
            for dz in range(-ir, ir + 1):
                for dx in range(-ir, ir + 1):
                    if dx * dx + dz * dz <= r2:
                        self.rel_put(cx + dx, y, cz + dz, "air")

    def pillar(self, dx: int, dz: int, y1: int, y2: int, block: str | list[str], rad: int = 1, seed: int = 0) -> None:
        for y in range(y1, y2 + 1):
            for ox in range(-rad, rad + 1):
                for oz in range(-rad, rad + 1):
                    if rad <= 1 or abs(ox) + abs(oz) <= rad * 2 - 1:
                        b = pick_gradient(block, dx + ox, y, dz + oz, seed) if isinstance(block, list) else block
                        self.rel_put(dx + ox, y, dz + oz, b)

    def add_curved_arch(
        self, x1: int, y1: int, z1: int, x2: int, y2: int, z2: int,
        peak_y: int, block: str | list[str], thickness: int = 0, seed: int = 0
    ) -> None:
        steps = max(24, int(math.hypot(x2 - x1, z2 - z1) * 2.2))
        for i in range(steps + 1):
            t = i / steps
            x = round(x1 + (x2 - x1) * t)
            z = round(z1 + (z2 - z1) * t)
            base_y = y1 + (y2 - y1) * t
            lift = 4.0 * t * (1.0 - t) * max(0.0, peak_y - max(y1, y2) * 0.5 - min(y1, y2) * 0.5)
            # Exact parabolic curve passing through y1 at t=0, peak_y at t=0.5, y2 at t=1
            y = round((1 - t) * (1 - t) * y1 + 2 * (1 - t) * t * (2 * peak_y - 0.5 * (y1 + y2)) + t * t * y2)
            for ox in range(-thickness, thickness + 1):
                for oy in range(0, thickness + 1):
                    for oz in range(-thickness, thickness + 1):
                        if abs(ox) + abs(oz) <= thickness + 1:
                            b = pick_gradient(block, x + ox, y + oy, z + oz, seed) if isinstance(block, list) else block
                            self.rel_put(x + ox, y + oy, z + oz, b)

    def add_brazier(self, dx: int, dy: int, dz: int, base_blk: str, fire_blk: str = "campfire[lit=true]") -> None:
        self.fill_box(dx - 1, dy, dz - 1, dx + 1, dy, dz + 1, base_blk)
        self.rel_put(dx, dy + 1, dz, base_blk)
        self.rel_put(dx, dy + 2, dz, fire_blk)

    def add_hanging_chandelier(
        self, dx: int, dz: int, top_y: int, drop: int,
        core_blk: str, rim_blk: str, lantern_blk: str = "lantern[hanging=true]"
    ) -> None:
        for y in range(top_y - drop + 1, top_y + 1):
            self.rel_put(dx, y, dz, "iron_chain[axis=y]")
        cy = top_y - drop
        self.rel_put(dx, cy, dz, core_blk)
        for ox, oz in ((-1, 0), (1, 0), (0, -1), (0, 1)):
            self.rel_put(dx + ox, cy, dz + oz, rim_blk)
            self.rel_put(dx + ox, cy - 1, dz + oz, lantern_blk)

    def add_floating_underside(self, radius: float, depth: int, pal: list[str], seed: int = 1) -> None:
        ir = int(math.ceil(radius))
        for dz in range(-ir, ir + 1):
            for dx in range(-ir, ir + 1):
                r = math.hypot(dx, dz)
                if r > radius:
                    continue
                t = max(0.0, 1.0 - (r / radius) ** 1.65)
                n = fbm2(dx * 0.11, dz * 0.11, seed, 3)
                d = max(1, int(round(depth * t * (0.65 + 0.55 * n))))
                for k in range(1, d + 1):
                    self.rel_put(dx, -k, dz, pick_gradient(pal, dx, -k, dz, seed + 7))

    def add_organic_tree(
        self, dx: int, base_y: int, dz: int,
        log_blk: str, leaf_blk: str, height: int = 8,
        pine: bool = False, palm: bool = False, seed: int = 0
    ) -> None:
        if palm:
            lean_x = 1 if (seed % 2 == 0) else -1
            lean_z = 1 if ((seed // 2) % 2 == 0) else -1
            cx, cz = dx, dz
            for step in range(height):
                if step in (height // 3, (2 * height) // 3):
                    cx += lean_x
                    cz += lean_z
                self.rel_put(cx, base_y + step, cz, log_blk)
            ty = base_y + height
            self.rel_put(cx, ty, cz, leaf_blk)
            for fx, fz in ((1, 0), (-1, 0), (0, 1), (0, -1), (1, 1), (-1, -1), (1, -1), (-1, 1)):
                for s in range(1, 5):
                    drop = 0 if s <= 2 else (1 if s == 3 else 2)
                    self.rel_put(cx + fx * s, ty - drop, cz + fz * s, leaf_blk)
            return

        for y in range(base_y, base_y + height):
            self.rel_put(dx, y, dz, log_blk)

        if pine:
            top = base_y + height
            self.rel_put(dx, top, dz, leaf_blk)
            self.rel_put(dx, top + 1, dz, leaf_blk)
            for layer in range(height - 2):
                yy = top - 1 - layer
                rad = min(3.5, 1.0 + (layer % 3) * 0.9 + layer * 0.25)
                ir = int(math.ceil(rad))
                for ox in range(-ir, ir + 1):
                    for oz in range(-ir, ir + 1):
                        if ox == 0 and oz == 0 and yy < top:
                            continue
                        if math.hypot(ox, oz) <= rad:
                            self.rel_put(dx + ox, yy, dz + oz, leaf_blk)
        else:
            top = base_y + height - 1
            for oy in range(-2, 3):
                rad = 3.2 if oy in (-1, 0) else (2.4 if oy in (-2, 1) else 1.4)
                ir = int(math.ceil(rad))
                for ox in range(-ir, ir + 1):
                    for oz in range(-ir, ir + 1):
                        d = math.hypot(ox, oz)
                        if d <= rad + (0.4 * _hash2(dx + ox, dz + oz, seed + oy) - 0.15):
                            if not (ox == 0 and oz == 0 and oy <= 0):
                                self.rel_put(dx + ox, top + oy, dz + oz, leaf_blk)

    def add_spectator_pavilion(
        self, dz_pos: int, floor_y: int, floor_pal: str | list[str],
        pillar_blk: str, rail_blk: str, roof_slab: str, light_blk: str,
        half_w: int = 8, half_d: int = 3
    ) -> None:
        # Solid panoramic viewing gallery cleanly outside combat perimeter
        for dx in range(-half_w, half_w + 1):
            for oz in range(-half_d, half_d + 1):
                z = dz_pos + oz
                is_edge = (abs(dx) == half_w or abs(oz) == half_d)
                b = pillar_blk if is_edge else (pick_gradient(floor_pal, dx, floor_y, z, 901) if isinstance(floor_pal, list) else floor_pal)
                self.rel_put(dx, floor_y, z, b)
                for cy in range(floor_y + 1, floor_y + 5):
                    self.rel_put(dx, cy, z, "air")
                if is_edge and not (abs(dx) <= 2 and oz == half_d):
                    self.rel_put(dx, floor_y + 1, z, rail_blk)
                if abs(dx) == half_w and abs(oz) == half_d:
                    for cy in range(floor_y + 1, floor_y + 5):
                        self.rel_put(dx, cy, z, pillar_blk)
                self.rel_put(dx, floor_y + 5, z, roof_slab)
        self.rel_put(-half_w + 2, floor_y + 4, dz_pos, light_blk)
        self.rel_put(0, floor_y + 4, dz_pos, light_blk)
        self.rel_put(half_w - 2, floor_y + 4, dz_pos, light_blk)

    def add_waiting_skybox(
        self, floor_y: int, frame_blk: str, trim_blk: str, center_blk: str,
        floor_glass: str, wall_glass: str, roof_slab: str, light_blk: str, glow_blk: str
    ) -> None:
        """100%-sealed 19x9x19 panoramic Waiting Skybox directly above arena center."""
        roof_y = floor_y + 7
        for dx in range(-9, 10):
            for dz in range(-9, 10):
                edge = max(abs(dx), abs(dz))
                # Floor (100% sealed)
                if edge == 9:
                    fb = frame_blk
                elif edge == 8:
                    fb = trim_blk
                elif abs(dx) <= 1 and abs(dz) <= 1:
                    fb = center_blk if (dx != 0 or dz != 0) else glow_blk
                elif abs(dx) == 0 or abs(dz) == 0:
                    fb = trim_blk
                else:
                    fb = floor_glass
                self.rel_put(dx, floor_y, dz, fb)

                # Clear interior
                for y in range(floor_y + 1, roof_y):
                    self.rel_put(dx, y, dz, "air")

                # Sealed walls
                if edge == 9:
                    for y in range(floor_y + 1, roof_y):
                        is_corner = abs(dx) >= 8 and abs(dz) >= 8
                        is_rib = (dx == 0 or dz == 0)
                        wb = frame_blk if (is_corner or y == roof_y - 1) else (trim_blk if is_rib else wall_glass)
                        self.rel_put(dx, y, dz, wb)

                # Sealed roof
                rb = frame_blk if edge == 9 else (glow_blk if (abs(dx) == 4 and abs(dz) == 4) else (trim_blk if edge == 8 else floor_glass))
                self.rel_put(dx, roof_y, dz, rb)
                if edge <= 8:
                    self.rel_put(dx, roof_y + 1, dz, roof_slab)

        for lx, lz in ((-5, -5), (5, -5), (-5, 5), (5, 5)):
            self.rel_put(lx, roof_y - 1, lz, light_blk)

    def encode(self) -> bytes:
        buf = io.BytesIO()
        buf.write(b"\x0a")
        _write_str(buf, "Schematic")

        _tag_int(buf, "Version", 2)
        _tag_int(buf, "DataVersion", DATA_VERSION)
        _tag_short(buf, "Width", self.w)
        _tag_short(buf, "Height", self.h)
        _tag_short(buf, "Length", self.l)
        _tag_int_array(buf, "Offset", [-self.cx, -self.y_origin, -self.cz])

        buf.write(b"\x0a")
        _write_str(buf, "Metadata")
        _tag_int(buf, "WEOffsetX", -self.cx)
        _tag_int(buf, "WEOffsetY", -self.y_origin)
        _tag_int(buf, "WEOffsetZ", -self.cz)
        buf.write(b"\x00")

        _tag_int(buf, "PaletteMax", len(self.rev_palette))
        buf.write(b"\x0a")
        _write_str(buf, "Palette")
        for name, pid in self.palette.items():
            _tag_int(buf, name, pid)
        buf.write(b"\x00")

        _tag_byte_array(buf, "BlockData", _encode_varints(self.blocks))
        buf.write(b"\x00")
        return gzip.compress(buf.getvalue(), compresslevel=6)


# ---------------------------------------------------------------------------
# Pro PvP Server Arena Architecture Engine (9 Distinct Visual Archetypes!)
# ---------------------------------------------------------------------------

@dataclass(frozen=True)
class ArenaTheme:
    archetype: str          # cathedral | colosseum | dojo | inferno | crystal | valley | fortress | cyber | harbor
    floor_pal: list[str]
    inner_pal: list[str]
    accent_ring: str
    cross_blk: str
    center_blk: str
    center_core: str
    wall_pal: list[str]
    trim_blk: str
    pillar_blk: str
    glass_a: str
    glass_b: str
    roof_blk: str
    rail_blk: str
    slab_blk: str
    light_blk: str
    glow_blk: str
    subfloor: str = "bedrock"
    tree_log: str = "oak_log"
    tree_leaf: str = "oak_leaves"
    tree_pine: bool = False
    tree_palm: bool = False
    wall_liquid: str | None = None
    brazier_fire: str = "campfire[lit=true]"
    seed: int = 1


def _build_pro_floor(c: VoxelCanvas, play_r: int, th: ArenaTheme, is_duel: bool) -> None:
    """
    Constructs a 100%-solid, ZERO-HOLE, ZERO-OBSTRUCTION competitive PvP combat deck
    modeled after PvP Legacy, Minemen Club & Stray.gg pro arenas.
    """
    # 1. 100% Unbreakable Bedrock / Solid Subfloor spanning ENTIRE arena + walls
    c.disk(play_r + 14, 0, th.subfloor)
    # 2. Solid full combat floor (r = play_r + 3 so perimeter seams NEVER have air holes!)
    c.disk(play_r + 3, 1, th.floor_pal, seed=th.seed + 1)
    # 3. Subtle inner competitive ring for clear spacing readability
    inner_r = int(play_r * 0.56)
    c.disk(inner_r, 1, th.inner_pal, seed=th.seed + 2)
    # 4. Crisp 1-block high-contrast pro perimeter warning stripe right at r = play_r - 1
    c.disk(play_r - 0.3, 1, th.accent_ring, play_r - 1.5)
    # 5. Subtle mid-ring spacing marker
    c.disk(inner_r + 0.6, 1, th.accent_ring, inner_r - 0.6)
    # 6. Clean cardinal sightlines (helps aim, pearl & strafe alignment)
    for t in range(-(play_r - 2), play_r - 1):
        c.rel_put(t, 1, 0, th.cross_blk)
        c.rel_put(0, 1, t, th.cross_blk)
    # 7. Crisp flush central competitive medallion
    med_r = 4 if is_duel else 6
    c.disk(med_r, 1, th.accent_ring)
    c.disk(med_r - 1.5, 1, th.center_blk)
    c.rel_put(0, 1, 0, th.center_core)
    # 8. On 1v1 Duel arenas, mark opposing spawn pads subtly on the flush floor!
    if is_duel:
        for sx in (-16, 16):
            c.fill_box(sx - 2, 1, -2, sx + 2, 1, 2, th.accent_ring)
            c.fill_box(sx - 1, 1, -1, sx + 1, 1, 1, th.center_blk)
            c.rel_put(sx, 1, 0, th.center_core)


def _decorate_perimeter_architecture(c: VoxelCanvas, play_r: int, th: ArenaTheme, is_duel: bool) -> None:
    """Builds dramatic, breathtaking pro-server outer architecture strictly OUTSIDE play_r."""
    wall_in = play_r + 1.0
    wall_out = play_r + (9.0 if is_duel else 13.0)
    wall_h = 16 if is_duel else 22
    spire_h = 30 if is_duel else 39
    arch_peak = 29 if is_duel else 38

    arch = th.archetype

    if arch == "valley":
        # Smooth low dressed retaining wall (y=2..6) sealing the combat perimeter cleanly,
        # surrounded by towering natural mountain cliffs, lush trees & sealed outer waterfalls!
        for y in range(2, 6):
            c.disk(wall_in + 2.5, y, th.wall_pal, wall_in, seed=th.seed + 10 + y)
        c.disk(wall_in + 2.6, 6, th.trim_blk, wall_in)

        ir = int(math.ceil(wall_out))
        for dz in range(-ir, ir + 1):
            for dx in range(-ir, ir + 1):
                r = math.hypot(dx, dz)
                if wall_in + 1.6 <= r <= wall_out:
                    n = fbm2(dx * 0.085, dz * 0.085, th.seed + 20, 3)
                    slope = min(1.0, (r - wall_in) / (5.0 if is_duel else 7.0))
                    taper = min(1.0, (wall_out + 0.6 - r) / 3.0)
                    mh = int(round((12 + (14 if is_duel else 22) * n) * slope * max(0.45, taper)))
                    mh = max(6, mh)
                    for y in range(1, mh + 1):
                        if y >= mh - 2 and mh >= (20 if is_duel else 27) and th.roof_blk == "snow_block":
                            blk = "snow_block" if y == mh else "calcite"
                        elif y == mh:
                            blk = th.floor_pal[0] if th.floor_pal[0] != "sand" else "smooth_sandstone"
                        else:
                            blk = pick_gradient(th.wall_pal, dx, y, dz, th.seed + 25)
                        c.rel_put(dx, y, dz, blk)

        # Scenic outer cliff waterfalls SAFELY behind a sealed rim wall (r = wall_in + 3.5)!
        if th.wall_liquid:
            for deg in (45, 135, 225, 315):
                rad = math.radians(deg)
                wx, wz = round((wall_in + 3.2) * math.cos(rad)), round((wall_in + 3.2) * math.sin(rad))
                for y in range(6, wall_h - 1):
                    c.rel_put(wx, y, wz, th.wall_liquid)
                # Catch basin behind the retaining wall so liquid never flows onto combat floor
                c.fill_box(wx - 1, 5, wz - 1, wx + 1, 5, wz + 1, th.trim_blk)
                c.rel_put(wx, 6, wz, th.wall_liquid)

        # Lush outer forest crowning the perimeter cliffs!
        tree_step = 40 if is_duel else 26
        tree_r = wall_in + (4.5 if is_duel else 6.5)
        for i, deg in enumerate(range(12, 360, tree_step)):
            rad = math.radians(deg)
            tx, tz = round(tree_r * math.cos(rad)), round(tree_r * math.sin(rad))
            # Find cliff top y
            top_y = 7
            for ty in range(34, 5, -1):
                if c.rel_get(tx, ty, tz) != "minecraft:air":
                    top_y = ty + 1
                    break
            c.add_organic_tree(
                tx, top_y, tz, th.tree_log, th.tree_leaf,
                height=(6 if is_duel else 8) + (i % 3),
                pine=th.tree_pine, palm=th.tree_palm, seed=th.seed + 50 + i
            )

        # 4 Warm Outpost Watch-Braziers perched on the retaining wall
        for deg in (0, 90, 180, 270):
            rad = math.radians(deg)
            bx, bz = round((wall_in + 1.5) * math.cos(rad)), round((wall_in + 1.5) * math.sin(rad))
            c.pillar(bx, bz, 2, 8, th.pillar_blk, 1, seed=th.seed + 40)
            c.add_brazier(bx, 9, bz, th.trim_blk, th.brazier_fire)
        return

    # --- Structured Architectural Perimeter (Cathedral / Colosseum / Dojo / Inferno / Crystal / Fortress / Cyber / Harbor) ---
    # 1. Solid outer enclosure wall (y = 2..wall_h) — 100% anti-escape!
    for y in range(2, wall_h + 1):
        c.disk(wall_out - 2.0, y, th.wall_pal, wall_in, seed=th.seed + 10 + y)
        if y in (2, wall_h // 2, wall_h):
            c.disk(wall_in + 1.4, y, th.trim_blk, wall_in - 0.1)

    # 2. Carve recessed glowing gothic/temple/neon stained-glass bays along the inner face (backed by solid outer wall!)
    bay_step = 30 if is_duel else 20
    for deg in range(0, 360, bay_step):
        rad = math.radians(deg)
        for spread in ((-1, 0, 1) if not is_duel else (0,)):
            ang = rad + math.radians(spread * 1.8)
            for rr in (wall_in + 0.5, wall_in + 1.5, wall_in + 2.5):
                gx, gz = round(rr * math.cos(ang)), round(rr * math.sin(ang))
                h_top = wall_h - (3 if spread == 0 else 5)
                for y in range(5, h_top):
                    if rr < wall_in + 1.2:
                        blk = th.glass_a if ((y + spread) % 2 == 0) else th.glass_b
                    elif rr < wall_in + 2.2 and th.wall_liquid and y >= 6 and y <= h_top - 2 and spread == 0:
                        blk = th.wall_liquid  # Glowing lava/water safely sealed BEHIND glass bay!
                    else:
                        blk = th.glow_blk if (y % 4 == 0) else th.pillar_blk
                    c.rel_put(gx, y, gz, blk)

    # 3. Archetype-specific iconic outer skyline!
    if arch == "colosseum":
        # Multi-tier Roman/Greek colonnaded open-arch gallery rising ABOVE the combat wall!
        for deg in range(0, 360, 12 if not is_duel else 20):
            rad = math.radians(deg)
            px, pz = round((wall_in + 2.5) * math.cos(rad)), round((wall_in + 2.5) * math.sin(rad))
            c.pillar(px, pz, wall_h, spire_h - 4, th.pillar_blk, 0 if is_duel else 1, seed=th.seed + 60)
            c.rel_put(px, spire_h - 3, pz, th.trim_blk)
            c.rel_put(px, spire_h - 2, pz, th.glow_blk)
        # Crown entablature ring linking all columns!
        for y in (spire_h - 5, spire_h - 4):
            c.disk(wall_in + 4.5, y, th.roof_blk, wall_in + 1.0)
        c.disk(wall_in + 4.8, spire_h - 3, th.trim_blk, wall_in + 0.8)
        # Stepped outer spectator tiers visible above wall
        for step in range(4):
            c.disk(wall_in + 5.0 + step * 1.6, wall_h + step, th.wall_pal, wall_in + 3.4 + step * 1.6, seed=th.seed + step)

    elif arch == "dojo":
        # 4 Iconic Japanese Torii Gates crowning N/S/E/W + Sweeping Sakura Pagoda Corner Roofs!
        gate_r = wall_in + 2.5
        for axis in (0, 1):
            for sign in (-1, 1):
                for side in (-5, 5):
                    tx = sign * round(gate_r) if axis == 0 else side
                    tz = side if axis == 0 else sign * round(gate_r)
                    c.pillar(tx, tz, wall_h, spire_h - 2, "crimson_planks", 1)
                    c.rel_put(tx, spire_h - 1, tz, "blackstone")
                # Sweeping upturned Torii crossbeams!
                for s in range(-7, 8):
                    lift = 1 if abs(s) >= 6 else 0
                    tx = sign * round(gate_r) if axis == 0 else s
                    tz = s if axis == 0 else sign * round(gate_r)
                    c.rel_put(tx, spire_h - 5, tz, "crimson_planks")
                    c.rel_put(tx, spire_h - 2 + lift, tz, "crimson_planks")
                    c.rel_put(tx, spire_h - 1 + lift, tz, "deepslate_tiles")
                # Hanging golden paper lantern beneath Torii center
                lx = sign * round(gate_r) if axis == 0 else 0
                lz = 0 if axis == 0 else sign * round(gate_r)
                c.rel_put(lx, spire_h - 6, lz, "lantern[hanging=true]")
        # Lush overhanging Cherry Blossom trees behind the dojo walls!
        for i, deg in enumerate(range(22, 360, 45)):
            rad = math.radians(deg)
            tx, tz = round((wall_in + 5.0) * math.cos(rad)), round((wall_in + 5.0) * math.sin(rad))
            c.add_organic_tree(tx, wall_h, tz, "cherry_log", "cherry_leaves", height=7 if is_duel else 9, seed=th.seed + 70 + i)

    elif arch == "crystal":
        # Giant sculpted angled Amethyst & Obsidian Crystal Spires erupting from the outer rim!
        num_spires = 6 if is_duel else 8
        for i in range(num_spires):
            deg = i * (360 // num_spires) + 22
            rad = math.radians(deg)
            bx, bz = round((wall_in + 4.5) * math.cos(rad)), round((wall_in + 4.5) * math.sin(rad))
            for step in range(spire_h - wall_h + 4):
                yy = wall_h - 2 + step
                # Lean dramatically slightly inward toward center
                lx = round(bx - step * 0.28 * math.cos(rad))
                lz = round(bz - step * 0.28 * math.sin(rad))
                rad_c = max(0, (2 if is_duel else 3) - step // 5)
                for ox in range(-rad_c, rad_c + 1):
                    for oz in range(-rad_c, rad_c + 1):
                        if abs(ox) + abs(oz) <= rad_c + 1:
                            blk = th.roof_blk if (step >= 5 and (ox + oz + step) % 2 == 0) else th.pillar_blk
                            c.rel_put(lx + ox, yy, lz + oz, blk)
            # Crown glow at crystal tip
            tip_x = round(bx - (spire_h - wall_h + 3) * 0.28 * math.cos(rad))
            tip_z = round(bz - (spire_h - wall_h + 3) * 0.28 * math.sin(rad))
            c.rel_put(tip_x, spire_h + 2, tip_z, th.glow_blk)
            c.rel_put(tip_x, spire_h + 3, tip_z, "end_rod[facing=up]")

    elif arch == "cyber":
        # Sleek geometric glowing neon ribs & floating corner prism beacons!
        for deg in range(0, 360, 45):
            rad = math.radians(deg)
            tx, tz = round((wall_in + 3.5) * math.cos(rad)), round((wall_in + 3.5) * math.sin(rad))
            c.pillar(tx, tz, 2, spire_h - 4, th.pillar_blk, 2 if not is_duel else 1, seed=th.seed + 80)
            for y in range(4, spire_h - 4):
                if y % 3 == 0:
                    c.rel_put(tx, y, tz, th.glow_blk)
            # Floating glowing crystal octahedron above each corner tower
            for oy in range(-3, 4):
                rr = 3 - abs(oy)
                for ox in range(-rr, rr + 1):
                    for oz in range(-rr, rr + 1):
                        if abs(ox) + abs(oz) <= rr:
                            c.rel_put(tx + ox, spire_h + oy, tz + oz, th.glow_blk if oy == 0 else th.glass_a)
        c.disk(wall_in + 4.0, wall_h + 1, th.glow_blk, wall_in + 2.0)

    else:
        # Cathedral / Inferno / Fortress / Harbor:
        # Dramatic Battlements + 4/8 Towering Pitched Spire Towers + Soaring Overhead Vault Arches!
        for deg in range(0, 360, 8):
            rad = math.radians(deg)
            mx, mz = round((wall_in + 1.5) * math.cos(rad)), round((wall_in + 1.5) * math.sin(rad))
            c.rel_put(mx, wall_h + 1, mz, th.trim_blk if deg % 16 == 0 else th.slab_blk)
            if deg % 16 == 0:
                c.rel_put(mx, wall_h + 2, mz, th.rail_blk)

        tower_degs = (45, 135, 225, 315) if is_duel else (0, 45, 90, 135, 180, 225, 270, 315)
        for deg in tower_degs:
            rad = math.radians(deg)
            tx, tz = round((wall_in + 4.0) * math.cos(rad)), round((wall_in + 4.0) * math.sin(rad))
            base_r = 2 if is_duel else 3
            c.pillar(tx, tz, 2, wall_h + 7, th.wall_pal, base_r, seed=th.seed + 90)
            # Steep conical pitched spire roof
            roof_steps = 8 if is_duel else 11
            for step in range(roof_steps):
                rs = max(0, (base_r + 1) - (step * (base_r + 1)) // roof_steps)
                yy = wall_h + 8 + step
                for ox in range(-rs, rs + 1):
                    for oz in range(-rs, rs + 1):
                        if abs(ox) + abs(oz) <= rs + 1:
                            c.rel_put(tx + ox, yy, tz + oz, th.trim_blk if step == 0 else th.roof_blk)
            c.rel_put(tx, wall_h + 8 + roof_steps, tz, th.glow_blk)
            c.rel_put(tx, wall_h + 9 + roof_steps, tz, "end_rod[facing=up]" if arch in ("crystal", "inferno") else "lantern")

            # Glowing braziers flanking the top rim
            bx, bz = round((wall_in + 1.5) * math.cos(rad)), round((wall_in + 1.5) * math.sin(rad))
            c.add_brazier(bx, wall_h + 1, bz, th.trim_blk, th.brazier_fire)

        # Soaring high decorative vaulted arches crossing gracefully far above combat height!
        span = int(wall_in + 2)
        c.add_curved_arch(-span, wall_h, 0, span, wall_h, 0, arch_peak, [th.pillar_blk, th.trim_blk], 0 if is_duel else 1, seed=th.seed + 95)
        c.add_curved_arch(0, wall_h, -span, 0, wall_h, span, arch_peak, [th.pillar_blk, th.trim_blk], 0 if is_duel else 1, seed=th.seed + 96)

        # Suspended atmospheric chandeliers safely high above combat (y = wall_h + 6..9)
        for deg in (45, 135, 225, 315):
            rad = math.radians(deg)
            cx_l = round((play_r * 0.72) * math.cos(rad))
            cz_l = round((play_r * 0.72) * math.sin(rad))
            c.add_hanging_chandelier(cx_l, cz_l, arch_peak - 2, 5, th.glow_blk, th.trim_blk, th.light_blk)


def build_themed_main_arena(th: ArenaTheme) -> VoxelCanvas:
    """Builds a spacious 120x58x120 Pro PvP Main/FFA arena (88-block wide hole-free floor!)."""
    c = VoxelCanvas(120, 58, 120)
    play_r = 44
    _build_pro_floor(c, play_r, th, is_duel=False)
    _decorate_perimeter_architecture(c, play_r, th, is_duel=False)
    # Elevated panoramic Spectator Pavilion cleanly outside combat floor on North wall
    c.add_spectator_pavilion(
        dz_pos=-(play_r + 3), floor_y=12, floor_pal=th.floor_pal,
        pillar_blk=th.pillar_blk, rail_blk=th.rail_blk, roof_slab=th.slab_blk, light_blk=th.light_blk,
        half_w=9, half_d=3
    )
    return c


def build_themed_duel_arena(th: ArenaTheme) -> VoxelCanvas:
    """Builds a spacious 76x40x76 Pro PvP 1v1 Duel arena (54-block wide hole-free floor!)."""
    c = VoxelCanvas(76, 40, 76)
    play_r = 27
    _build_pro_floor(c, play_r, th, is_duel=True)
    _decorate_perimeter_architecture(c, play_r, th, is_duel=True)
    # Elevated panoramic Spectator Balcony cleanly outside combat floor on North wall
    c.add_spectator_pavilion(
        dz_pos=-(play_r + 2), floor_y=10, floor_pal=th.floor_pal,
        pillar_blk=th.pillar_blk, rail_blk=th.rail_blk, roof_slab=th.slab_blk, light_blk=th.light_blk,
        half_w=6, half_d=2
    )
    return c


def build_crystal_terrain_pit(variant: str) -> VoxelCanvas:
    """
    Builds a massive 120x68x120 Deep Crystal Terrain Bedrock Pit (88-block diameter crater!):
      - y=0       : 100%-sealed unbreakable solid BEDROCK foundation!
      - y=1..15   : 15 FULL BLOCKS of 100%-solid layered diggable/blastable earth (ZERO holes!)
      - y=15      : Flat crisp pro surface (spawns at y=16 -> zero accidental pits/holes!)
      - r=45..58  : Towering 46-block crater cliffs & amethyst/obsidian spires
      - y=56..64  : 100%-sealed themed Waiting Skybox
    """
    c = VoxelCanvas(120, 68, 120)
    play_r = 44

    if variant == "mesa":
        deep_pal = ["deepslate", "cobbled_deepslate", "obsidian", "deepslate", "tuff"]
        mid_pal = ["red_sandstone", "terracotta", "orange_terracotta", "stone", "red_terracotta"]
        sub_pal = ["red_sandstone", "smooth_red_sandstone", "orange_terracotta", "terracotta"]
        surf_pal = ["smooth_red_sandstone", "red_sandstone", "orange_terracotta", "smooth_red_sandstone"]
        wall_pal = ["terracotta", "red_terracotta", "orange_terracotta", "yellow_terracotta", "red_sandstone"]
        spire_top = "gold_block"
        glass_a, glass_b = "orange_stained_glass", "red_stained_glass"
        trim, rail, slab, light = "polished_blackstone_bricks", "red_sandstone_wall", "red_sandstone_slab[type=bottom]", "lantern[hanging=true]"
        seed = 410
    elif variant == "frost":
        deep_pal = ["deepslate", "cobbled_deepslate", "tuff", "obsidian", "deepslate"]
        mid_pal = ["stone", "andesite", "calcite", "cobblestone", "stone"]
        sub_pal = ["calcite", "diorite", "polished_diorite", "stone"]
        surf_pal = ["snow_block", "calcite", "polished_diorite", "snow_block"]  # 100% NON-SLIPPERY!
        wall_pal = ["deepslate_bricks", "packed_ice", "calcite", "snow_block", "prismarine_bricks"]
        spire_top = "diamond_block"
        glass_a, glass_b = "light_blue_stained_glass", "cyan_stained_glass"
        trim, rail, slab, light = "prismarine_bricks", "prismarine_wall", "quartz_slab[type=bottom]", "soul_lantern[hanging=true]"
        seed = 440
    else:
        # Classic Emerald Canyon Bedrock Pit
        deep_pal = ["deepslate", "cobbled_deepslate", "tuff", "deepslate", "obsidian"]
        mid_pal = ["stone", "stone", "andesite", "cobblestone", "stone"]
        sub_pal = ["dirt", "dirt", "coarse_dirt", "dirt"]
        surf_pal = ["grass_block", "grass_block", "grass_block", "moss_block"]
        wall_pal = ["deepslate_bricks", "obsidian", "cobbled_deepslate", "blackstone", "crying_obsidian"]
        spire_top = "amethyst_block"
        glass_a, glass_b = "purple_stained_glass", "magenta_stained_glass"
        trim, rail, slab, light = "obsidian", "end_stone_brick_wall", "purpur_slab[type=bottom]", "end_rod[facing=down]"
        seed = 380

    # 1. 100% solid unbreakable bedrock foundation
    c.disk(58, 0, "bedrock")
    # 2. 15 full layers of 100% solid diggable earth across r = play_r + 3
    for y in range(1, 6):
        c.disk(play_r + 3, y, deep_pal, seed=seed + y)
    for y in range(6, 12):
        c.disk(play_r + 3, y, mid_pal, seed=seed + 10 + y)
    for y in range(12, 15):
        c.disk(play_r + 3, y, sub_pal, seed=seed + 20 + y)
    c.disk(play_r + 3, 15, surf_pal, seed=seed + 30)

    # Flush center obsidian/amethyst marker at surface y=15
    c.disk(6, 15, "obsidian", 4.0)
    c.disk(4, 15, "crying_obsidian")
    c.rel_put(0, 15, 0, spire_top)
    c.disk(play_r - 0.3, 15, "obsidian", play_r - 1.5)

    # 3. Massive Indestructible Crater Rim Cliffs (r = 45..58, y = 1..42)
    for y in range(1, 41):
        c.disk(58, y, wall_pal, play_r + 1.0, seed=seed + 40 + y)
        if y in (16, 28, 39):
            c.disk(play_r + 2.5, y, trim, play_r + 0.8)

    # Glowing Rift Windows around upper canyon walls
    for deg in range(0, 360, 20):
        rad = math.radians(deg)
        for rr in (play_r + 1.5, play_r + 2.5, play_r + 3.5):
            gx, gz = round(rr * math.cos(rad)), round(rr * math.sin(rad))
            for y in range(21, 36):
                c.rel_put(gx, y, gz, glass_a if (y % 2 == 0) else glass_b)

    # 8 Towering Rim Spires rising to y = 51
    for deg in range(0, 360, 45):
        rad = math.radians(deg)
        tx, tz = round((play_r + 5.5) * math.cos(rad)), round((play_r + 5.5) * math.sin(rad))
        c.pillar(tx, tz, 16, 44, wall_pal, 2, seed=seed + 90 + deg)
        for step in range(7):
            rs = max(0, 2 - step // 3)
            for ox in range(-rs, rs + 1):
                for oz in range(-rs, rs + 1):
                    c.rel_put(tx + ox, 44 + step, tz + oz, spire_top if step >= 3 else trim)
        c.rel_put(tx, 51, tz, "sea_lantern")
        c.rel_put(tx, 52, tz, "end_rod[facing=up]")

    # Elevated Spectator Pavilion overlooking the crater (dz = -(play_r + 3), floor_y = 28 -> spawn dy = 29)
    c.add_spectator_pavilion(
        dz_pos=-(play_r + 3), floor_y=28, floor_pal=[trim, "purpur_block" if variant == "emerald" else trim],
        pillar_blk=trim, rail_blk=rail, roof_slab=slab, light_blk=light, half_w=9, half_d=3
    )
    return c


# ---------------------------------------------------------------------------
# 1. FLAGSHIP MAIN EVENT LOBBY — Imperial Pro PvP Citadel Hub (124x64x124)
# ---------------------------------------------------------------------------

def build_spawn_lobby() -> VoxelCanvas:
    """
    100x Upgraded Pro PvP Server Hub (Minemen Club x Stray.gg x Hypixel style):
      - 100% solid, hole-free Imperial Marble, Deepslate & Gold Grand Plaza (r=42)
      - Player spawn at (0, 2, 0) facing NORTH (yaw=180) with unobstructed cinematic sightline
      - 4 Symmetric Elevated Hero NPC Pedestals (y=2 top -> NPC stands at y=3.0!):
          * JOIN EVENT        (-3, 3, -8)
          * 1v1 DUEL QUEUE    (+3, 3, -8)
          * WARMUP FFA PITS   (-8, 3, -5)
          * STATS & KIT EDIT  (+8, 3, -5)
      - Dedicated West & East Marble Leaderboard Pavilions (-16, 2, -2) & (+16, 2, -2)
      - Colossal 38-Block North Imperial Gate & Enchanted Sword Monument (z=-30..-38)
      - 12-Column Open-Sky Golden Crown Rotunda & Floating Celestial Crystal Beacon
      - Raised Walled Marble Fountains (ZERO floor holes!), Sakura & Oak Botanical Ring
      - 44-Jump Mathematically Verified Sky Parkour from (22, 2, -18) to (10, 19, -37)!
    """
    c = VoxelCanvas(124, 64, 124, y_origin=16)
    rock_pal = ["deepslate", "tuff", "stone", "andesite", "blackstone", "cobbled_deepslate"]
    c.add_floating_underside(42.0, 16, rock_pal, seed=901)

    # Glowing Amethyst & Cyan Crystal Stalactite Roots hanging under the sky island
    for deg in range(0, 360, 30):
        rad = math.radians(deg)
        rx, rz = round(25 * math.cos(rad)), round(25 * math.sin(rad))
        for y in range(-13, -3):
            c.rel_put(rx, y, rz, "sea_lantern" if y == -13 else ("cyan_stained_glass" if y % 2 == 0 else "amethyst_block"))

    # --- Layer 1: 100% Solid, Hole-Free Multi-Ring Grand Marble & Deepslate Plaza ---
    c.disk(42, 0, "deepslate_bricks")
    # Lush botanical garden ring (r=31..42)
    c.disk(42, 1, ["grass_block", "moss_block", "grass_block", "moss_block"], 30.5, seed=902)
    # Grand sunlit marble promenade (r=18..31)
    c.disk(31, 1, ["quartz_bricks", "smooth_quartz", "calcite", "polished_diorite"], 17.5, seed=903)
    # Sleek obsidian-deepslate inner courtyard (r=10..18)
    c.disk(18, 1, ["polished_blackstone_bricks", "deepslate_tiles", "polished_blackstone"], 9.5, seed=904)
    # Radiant golden & cyan center spawn medallion (r=0..10)
    c.disk(10, 1, ["quartz_bricks", "chiseled_quartz_block"])
    c.disk(6, 1, "gold_block")
    c.disk(4, 1, "cyan_stained_glass")
    c.disk(4, 0, "sea_lantern")
    c.disk(2, 1, "quartz_bricks")
    c.rel_put(0, 1, 0, "sea_lantern")

    # Crisp Gold-Trimmed Axial Grand Avenues (flush with y=1!)
    for t in range(-36, 37):
        for w in (-2, -1, 0, 1, 2):
            if abs(w) == 2:
                blk = "polished_blackstone_bricks"
            elif abs(w) == 1:
                blk = "quartz_bricks"
            else:
                blk = "gold_block" if abs(t) % 4 == 0 else "cyan_stained_glass"
            c.rel_put(t, 1, w, blk)
            c.rel_put(w, 1, t, blk)
            if blk == "cyan_stained_glass":
                c.rel_put(t, 0, w, "sea_lantern")
                c.rel_put(w, 0, t, "sea_lantern")

    # --- Layer 2: 4 SYMMETRIC ELEVATED HERO NPC PEDESTALS (Zero Crowding, Pro-Server Arc!) ---
    npc_pedestals = [
        (-3, -8, "gold_block", "gilded_blackstone"),          # 1. JOIN EVENT (Center-Left)
        (3, -8, "diamond_block", "prismarine_bricks"),        # 2. 1v1 DUEL QUEUE (Center-Right)
        (-8, -5, "red_nether_bricks", "polished_blackstone"), # 3. WARMUP FFA PITS (Outer-Left)
        (8, -5, "amethyst_block", "quartz_bricks"),           # 4. STATS & KIT EDITOR (Outer-Right)
    ]
    for px, pz, core_blk, rim_blk in npc_pedestals:
        # 3x3 raised royal dais at y=2 (NPC stands cleanly at y=3.0!)
        c.fill_box(px - 1, 2, pz - 1, px + 1, 2, pz + 1, rim_blk)
        c.rel_put(px, 2, pz, core_blk)
        c.rel_put(px, 1, pz, "sea_lantern")
        # Crisp step-up trim on edges
        for ox, oz in ((-2, 0), (2, 0), (0, -2), (0, 2)):
            c.rel_put(px + ox, 1, pz + oz, "gold_block")

    # --- Layer 3: Dedicated WEST (Top Elo) & EAST (Top Wins) Hologram Pedestal Pavilions ---
    for sx, core_blk, glass_blk in ((-16, "gold_block", "yellow_stained_glass"), (16, "diamond_block", "cyan_stained_glass")):
        # Sculpted pedestal base at (sx, 2, -2) for crisp floating hologram & 3D trophy!
        c.fill_box(sx - 2, 2, -4, sx + 2, 2, 0, "polished_blackstone_bricks")
        c.fill_box(sx - 1, 2, -3, sx + 1, 2, -1, core_blk)
        c.rel_put(sx, 2, -2, "sea_lantern")
        # Back ornate marble archway framing each leaderboard cleanly!
        back_x = sx + (-3 if sx < 0 else 3)
        for oz in (-5, 1):
            c.pillar(back_x, oz, 2, 10, "quartz_pillar", 0)
            c.rel_put(back_x, 11, oz, "gold_block")
            c.rel_put(back_x, 12, oz, "sea_lantern")
        c.add_curved_arch(back_x, 9, -5, back_x, 9, 1, 13, ["quartz_bricks", "gold_block"], 0)
        for oz in range(-4, 1):
            for y in range(3, 10):
                c.rel_put(back_x + (-1 if sx < 0 else 1), y, oz, glass_blk)

    # --- Layer 4: Soaring 12-Column Open-Sky Golden Crown Rotunda (r=23, Unobstructed Interior!) ---
    for deg in range(15, 360, 30):
        rad = math.radians(deg)
        cx, cz = round(23 * math.cos(rad)), round(23 * math.sin(rad))
        # Leave Parkour Start Pad area (dx in 20..24, dz in -20..-17) 100% clear!
        if 17 <= cx <= 27 and -23 <= cz <= -14:
            continue
        c.fill_box(cx - 1, 2, cz - 1, cx + 1, 2, cz + 1, "polished_blackstone_bricks")
        c.pillar(cx, cz, 3, 21, ["quartz_pillar", "quartz_bricks"], 0, seed=910)
        c.rel_put(cx, 22, cz, "gold_block")
        c.rel_put(cx, 23, cz, "sea_lantern")
        c.add_curved_arch(cx, 22, cz, 0, 35, 0, 38, ["gold_block", "quartz_bricks"], 0)

    # Upper Golden Halo Ring at y=22
    for deg in range(0, 360, 2):
        rad = math.radians(deg)
        rx, rz = round(23 * math.cos(rad)), round(23 * math.sin(rad))
        c.rel_put(rx, 22, rz, "gold_block" if deg % 8 == 0 else "quartz_bricks")
        if deg % 16 == 0:
            c.rel_put(rx, 23, rz, "sea_lantern")

    # Giant Glowing Celestial Diamond Crown suspended at apex (0, 31..41, 0)
    for oy in range(-5, 6):
        rad_d = 4 - abs(oy)
        if rad_d < 0:
            continue
        for ox in range(-rad_d, rad_d + 1):
            for oz in range(-rad_d, rad_d + 1):
                if abs(ox) + abs(oz) <= rad_d:
                    blk = "sea_lantern" if (abs(oy) <= 1 and abs(ox) + abs(oz) <= 1) else (
                        "gold_block" if (oy == 0 and abs(ox) + abs(oz) == rad_d) else "cyan_stained_glass"
                    )
                    c.rel_put(ox, 36 + oy, oz, blk)

    # --- Layer 5: MONUMENTAL NORTH IMPERIAL GATE & COLOSSAL ENCHANTED SWORD (z = -28..-38) ---
    for side in (-12, 12):
        c.pillar(side, -30, 2, 27, ["quartz_bricks", "deepslate_bricks", "smooth_quartz"], 3, seed=920)
        for y in range(7, 24):
            c.rel_put(side, y, -27, "cyan_stained_glass")
            c.rel_put(side, y, -33, "cyan_stained_glass")
        for step in range(13):
            r_roof = max(0, 4 - step // 3)
            yy = 28 + step
            for ox in range(-r_roof, r_roof + 1):
                for oz in range(-r_roof, r_roof + 1):
                    if abs(ox) + abs(oz) <= r_roof + 1:
                        is_edge = abs(ox) == r_roof or abs(oz) == r_roof
                        c.rel_put(side + ox, yy, -30 + oz, "gold_block" if (step == 0 and is_edge) else "cyan_terracotta")
        c.rel_put(side, 41, -30, "gold_block")
        c.rel_put(side, 42, -30, "sea_lantern")
        c.rel_put(side, 43, -30, "end_rod[facing=up]")

    c.add_curved_arch(-12, 21, -30, 12, 21, -30, 31, ["quartz_bricks", "gold_block"], 1)
    c.rel_put(0, 32, -30, "gold_block")
    c.rel_put(0, 33, -30, "sea_lantern")

    # Giant 36-Block Sculpted Enchanted Diamond & Gold Sword Monument at (0, 2..40, -35)
    c.fill_box(-6, 2, -37, 6, 4, -33, "polished_blackstone_bricks")
    c.fill_box(-4, 5, -36, 4, 5, -34, "gold_block")
    for y in range(6, 33):
        c.rel_put(0, y, -35, "sea_lantern" if y % 4 == 0 else "diamond_block")
        c.rel_put(-1, y, -35, "light_blue_stained_glass")
        c.rel_put(1, y, -35, "light_blue_stained_glass")
        c.rel_put(0, y, -34, "cyan_stained_glass")
        c.rel_put(0, y, -36, "cyan_stained_glass")
    for y in range(33, 38):
        c.rel_put(0, y, -35, "diamond_block" if y < 37 else "sea_lantern")
    c.rel_put(0, 38, -35, "end_rod[facing=up]")
    c.fill_box(-7, 11, -36, 7, 12, -34, "gold_block")
    c.rel_put(-7, 13, -35, "sea_lantern")
    c.rel_put(7, 13, -35, "sea_lantern")
    c.rel_put(0, 12, -34, "amethyst_block")
    c.add_brazier(-8, 2, -25, "polished_blackstone_bricks", "campfire[lit=true]")
    c.add_brazier(8, 2, -25, "polished_blackstone_bricks", "campfire[lit=true]")

    # --- Layer 6: SOUTH ROYAL OBSERVATORY PAVILION (z = +27..+36) ---
    c.fill_box(-8, 2, 27, 8, 3, 36, "quartz_bricks")
    c.fill_box(-4, 2, 26, 4, 2, 26, "quartz_stairs[facing=south,half=bottom]")
    c.fill_box(-2, 3, 27, 2, 3, 35, "red_wool")
    for px in (-7, 7):
        for pz in (28, 35):
            c.pillar(px, pz, 4, 15, "quartz_pillar", 0)
            c.rel_put(px, 16, pz, "gold_block")
    for y in range(16, 22):
        span = 7 - (y - 16)
        c.fill_box(-span, y, 31 - max(2, span // 2), span, y, 31 + max(2, span // 2),
                   "gold_block" if y in (16, 21) else "cyan_terracotta")
    c.rel_put(0, 22, 31, "sea_lantern")

    # --- Layer 7: Raised Sculpted Marble Fountains (100% Walled — Zero Floor Holes!) & Botanical Gardens ---
    for fx, fz in ((-27, -23), (-27, 23), (27, 23)):
        c.fill_box(fx - 3, 2, fz - 3, fx + 3, 2, fz + 3, "quartz_bricks")
        c.fill_box(fx - 2, 2, fz - 2, fx + 2, 2, fz + 2, "prismarine_bricks")
        c.fill_box(fx - 2, 3, fz - 2, fx + 2, 3, fz + 2, "quartz_slab[type=bottom]")
        c.fill_box(fx - 1, 3, fz - 1, fx + 1, 3, fz + 1, "water")
        c.pillar(fx, fz, 2, 6, "quartz_pillar", 0)
        c.rel_put(fx, 7, fz, "sea_lantern")

    # Sculpted Perimeter Balustrade around r = 41.5 so players never fall off accidentally!
    for deg in range(0, 360, 2):
        rad = math.radians(deg)
        dx, dz = round(41.2 * math.cos(rad)), round(41.2 * math.sin(rad))
        if abs(dx) <= 6 and dz <= -34:
            continue
        c.rel_put(dx, 2, dz, "quartz_bricks" if deg % 8 == 0 else "polished_blackstone_brick_wall")
        if deg % 18 == 0:
            c.pillar(dx, dz, 2, 5, "quartz_pillar", 0)
            c.rel_put(dx, 6, dz, "gold_block")
            c.rel_put(dx, 7, dz, "lantern")

    # Lush Cherry Blossom & Ancient Oak Trees in the Botanical Outer Terrace
    garden_trees = [
        (-35, -12, "cherry_log", "cherry_leaves", 8, 951),
        (-21, -33, "oak_log", "oak_leaves", 9, 952),
        (21, -33, "cherry_log", "cherry_leaves", 8, 953),
        (-35, 12, "oak_log", "oak_leaves", 9, 954),
        (35, 12, "cherry_log", "cherry_leaves", 9, 955),
        (-21, 33, "cherry_log", "cherry_leaves", 8, 956),
        (21, 33, "oak_log", "oak_leaves", 8, 957),
        (36, -6, "cherry_log", "cherry_leaves", 8, 958),
    ]
    for tx, tz, trunk, leaves, th, tseed in garden_trees:
        c.add_organic_tree(tx, 2, tz, trunk, leaves, height=th, seed=tseed)

    # 4 Orbiting Floating Sky Islets for epic horizon depth
    islets = [(-50, 17, -36, "cherry_log", "cherry_leaves"), (50, 19, 36, "cherry_log", "cherry_leaves"),
              (-50, 18, 36, "spruce_log", "spruce_leaves"), (50, 17, -36, "oak_log", "oak_leaves")]
    for ix, iy, iz, itrk, ilvs in islets:
        for ox in range(-5, 6):
            for oz in range(-5, 6):
                d = math.hypot(ox, oz)
                if d <= 5.0:
                    depth = int(round((1.0 - d / 5.2) * 6.0))
                    c.rel_put(ix + ox, iy, iz + oz, "grass_block" if d <= 4.0 else "moss_block")
                    for dd in range(1, depth + 1):
                        c.rel_put(ix + ox, iy - dd, iz + oz, "stone" if dd <= 2 else "deepslate")
        c.add_organic_tree(ix, iy + 1, iz, itrk, ilvs, height=6, pine=(itrk == "spruce_log"), seed=960 + abs(ix))
        c.rel_put(ix + 2, iy + 1, iz, "sea_lantern")

    # --- Layer 8: Playable Illuminated Sky-Parkour (EXACT EventManager Start & Finish Coordinates!) ---
    # Start Gold Pad: dx in 20..24, dz in -20..-17, y=2 (player stands at y=3)
    # Finish Crown Pad: (10, 19, -37) (player stands at y=20)
    parkour_colors = ["lime_concrete", "cyan_concrete", "light_blue_concrete", "yellow_concrete", "orange_concrete", "magenta_concrete"]
    c.fill_box(20, 2, -20, 24, 2, -17, "gold_block")
    c.rel_put(22, 1, -18, "sea_lantern")
    # Lead-out pads gently stepping out to the outer sky ring (r=44.5)
    lead_pads = [
        (22, 2, -18, 2),
        (26, 3, -20, 1),
        (30, 3, -22, 1),
        (34, 4, -24, 1),
    ]
    for bx, by, bz, _ in lead_pads[1:]:
        c.fill_box(bx - 1, by, bz - 1, bx + 1, by, bz + 1, "lime_concrete")
        c.rel_put(bx, by - 1, bz, "sea_lantern")

    parkour_pads = list(lead_pads)
    total_steps = 50
    for step in range(total_steps):
        t = step / (total_steps - 1)
        ang = math.radians(-35.0 + t * 320.0)  # -35 deg -> +285 deg (sweeps cleanly around r=44.5 -> finishes near 10, 19, -37!)
        rad = 44.5 - t * 6.0 if t > 0.88 else 44.5
        px = round(rad * math.cos(ang))
        pz = round(rad * math.sin(ang))
        py = 4 + round(t * 15.0)
        blk = parkour_colors[step % len(parkour_colors)]
        if step == total_steps - 1:
            px, py, pz = 10, 19, -37
            c.fill_box(px - 2, py, pz - 2, px + 2, py, pz + 2, "gold_block")
            c.rel_put(px, py, pz, "diamond_block")
            c.rel_put(px, py - 1, pz, "sea_lantern")
            for cx_o in (-2, 2):
                for cz_o in (-2, 2):
                    c.rel_put(px + cx_o, py + 1, pz + cz_o, "quartz_pillar")
                    c.rel_put(px + cx_o, py + 2, pz + cz_o, "sea_lantern")
            parkour_pads.append((px, py, pz, 2))
        else:
            c.fill_box(px - 1, py, pz - 1, px + 1, py, pz + 1, blk)
            c.rel_put(px, py - 1, pz, "sea_lantern")
            parkour_pads.append((px, py, pz, 1))

    # Mathematically verify EVERY parkour jump is 100% playable in normal Minecraft sprint-jump physics!
    for i in range(1, len(parkour_pads)):
        x0, y0, z0, r0 = parkour_pads[i - 1]
        x1, y1, z1, r1 = parkour_pads[i]
        dy = y1 - y0
        if dy > 1:
            raise AssertionError(f"Lobby parkour step {i} rises +{dy} blocks (max is +1)")
        gap_x = max(0, abs(x1 - x0) - (r0 + r1) - 1)
        gap_z = max(0, abs(z1 - z0) - (r0 + r1) - 1)
        edge_gap = math.hypot(gap_x, gap_z)
        max_gap = 3.0 if dy == 1 else 3.6
        if edge_gap > max_gap:
            raise AssertionError(f"Lobby parkour step {i} gap {edge_gap:.2f} > {max_gap} ({x0},{y0},{z0})->({x1},{y1},{z1})")

    # Keep spawn center, all 4 NPC pedestals, and hologram lanes 100% unobstructed!
    c.clear_cylinder(0, 0, 2, 16, 4.5)
    for px, pz, _, _ in npc_pedestals:
        c.clear_cylinder(px, pz, 3, 12, 2.0)
    return c


# ---------------------------------------------------------------------------
# 2. ROYAL CHAMPIONS WINNER PODIUM — Monumental Victory Stage (96x52x96)
# ---------------------------------------------------------------------------

def build_winner_podium() -> VoxelCanvas:
    """
    100x Upgraded Royal Olympic Champions Stage (96x52x96, y_origin=12):
      - #1 Champion Gold Throne Podium: (0, y=2..4, z=-6) -> stands at (0, 5, -6)
      - #2 Runner-Up Silver Podium:     (-8, y=2..3, z=-6) -> stands at (-8, 4, -6)
      - #3 Third-Place Copper Podium:   (+8, y=2..2, z=-6) -> stands at (+8, 3, -6)
      - Crowd Celebration Gallery:      (0, y=2, z=9) facing straight toward the 3 Champions!
      - Towering 34-Block Golden Triumph Arch + Giant Sculpted Floating Victory Crown behind #1!
      - Sweeping 6-Tier Curved Marble Amphitheater & Fiery Celebration Braziers!
    """
    c = VoxelCanvas(96, 52, 96, y_origin=12)
    c.add_floating_underside(37.0, 12, ["deepslate", "tuff", "stone", "polished_blackstone"], seed=1001)

    c.disk(36, 0, "deepslate_bricks")
    c.disk(35, 1, ["quartz_bricks", "smooth_quartz", "chiseled_quartz_block"], seed=1002)
    c.disk(26, 1, ["polished_blackstone_bricks", "deepslate_tiles", "polished_blackstone"], seed=1003)
    c.disk(18, 1, ["quartz_bricks", "smooth_quartz", "calcite"], seed=1004)

    # Grand Royal Red Velvet & Gold Carpet leading from Crowd Arena straight to the Stage!
    c.fill_box(-3, 1, -14, 3, 1, 22, "red_wool")
    for z in range(-14, 23):
        c.rel_put(-4, 1, z, "gold_block")
        c.rel_put(4, 1, z, "gold_block")
        if z % 4 == 0:
            c.rel_put(0, 1, z, "sea_lantern")

    # Sweeping 6-Tier Curved Marble Amphitheater Bleachers on South/East/West sides!
    for tier in range(6):
        r_in = 19.5 + tier * 2.1
        r_out = r_in + 2.2
        for deg in range(-25, 206, 2):
            rad = math.radians(deg)
            for rr in (r_in, r_in + 1.0, r_out):
                dx, dz = round(rr * math.cos(rad)), round(rr * math.sin(rad))
                if abs(dx) <= 4 and dz > 0:
                    continue
                for y in range(2, 2 + tier + 1):
                    c.rel_put(dx, y, dz, "quartz_bricks" if y == 2 + tier else "smooth_quartz")

    # Outer Victory Colonnade Ring (16 Fluted Marble & Gold Pillars!)
    for deg in range(0, 360, 3):
        rad = math.radians(deg)
        dx, dz = round(34.0 * math.cos(rad)), round(34.0 * math.sin(rad))
        c.rel_put(dx, 2, dz, "polished_blackstone_brick_wall")
        if deg % 24 == 0:
            c.pillar(dx, dz, 2, 16, "quartz_pillar", 1)
            c.rel_put(dx, 17, dz, "gold_block")
            c.rel_put(dx, 18, dz, "sea_lantern")

    # --- The 3 Royal Medal Podiums (EXACT EventManager Coordinates!) ---
    # 1st Place GRAND GOLD CHAMPION PODIUM (0, y=2..4, z=-6) -> Champion stands at y=5
    c.fill_box(-3, 2, -9, 3, 4, -3, "gold_block")
    c.fill_box(-2, 4, -8, 2, 4, -4, "gilded_blackstone")
    c.rel_put(0, 4, -6, "sea_lantern")
    c.fill_box(-2, 2, -2, 2, 2, -2, "quartz_stairs[facing=north,half=bottom]")
    c.fill_box(-2, 3, -3, 2, 3, -3, "gold_block")
    # 2nd Place GRAND SILVER PODIUM (-8, y=2..3, z=-6) -> Runner-Up stands at y=4
    c.fill_box(-10, 2, -8, -6, 3, -4, "iron_block")
    c.fill_box(-9, 3, -7, -7, 3, -5, "quartz_bricks")
    c.rel_put(-8, 3, -6, "sea_lantern")
    # 3rd Place GRAND BRONZE PODIUM (+8, y=2..2, z=-6) -> Third Place stands at y=3
    c.fill_box(6, 2, -8, 10, 2, -4, "waxed_copper_block")
    c.rel_put(8, 2, -6, "sea_lantern")

    # --- Monumental 34-Block Golden Triumph Arch & Giant Sculpted Victory Crown (z=-17) ---
    for sx in (-13, 13):
        c.pillar(sx, -17, 2, 24, ["quartz_pillar", "gold_block", "quartz_bricks"], 2, seed=1010)
        c.rel_put(sx, 25, -17, "gold_block")
        c.rel_put(sx, 26, -17, "diamond_block")
        c.rel_put(sx, 27, -17, "sea_lantern")
        c.add_brazier(sx, 2, -11, "gold_block", "campfire[lit=true]")
        c.add_brazier(sx // 2, 2, -12, "polished_blackstone_bricks", "campfire[lit=true]")
    c.add_curved_arch(-13, 21, -17, 13, 21, -17, 31, ["gold_block", "quartz_bricks"], 1)
    # Giant Sculpted Golden Victory Crown atop the Triumph Arch (y=32..37)
    for ox in range(-4, 5):
        c.rel_put(ox, 32, -17, "gold_block")
        if abs(ox) in (0, 2, 4):
            c.rel_put(ox, 33, -17, "gold_block")
            c.rel_put(ox, 34, -17, "diamond_block" if ox == 0 else "sea_lantern")
    c.rel_put(0, 35, -17, "sea_lantern")
    c.rel_put(0, 36, -17, "end_rod[facing=up]")

    # Decorative Crimson & Gold Victory Banners flanking the stage backdrop
    for bx in (-9, -5, 5, 9):
        for y in range(6, 19):
            c.rel_put(bx, y, -16, "gold_block" if y in (6, 18) else "red_wool")

    # Guarantee 100% clear podiums & crowd deck!
    c.clear_cylinder(0, -6, 5, 16, 2.8)
    c.clear_cylinder(-8, -6, 4, 14, 2.2)
    c.clear_cylinder(8, -6, 3, 14, 2.2)
    c.clear_cylinder(0, 9, 2, 12, 4.5)
    return c


# ---------------------------------------------------------------------------
# 3. GRAND ESPORTS TOURNAMENT HALL — Championship Stadium (116x56x116)
# ---------------------------------------------------------------------------

def build_tournament_lobby() -> VoxelCanvas:
    """
    100x Upgraded Grand Esports Championship Hall (116x56x116, y_origin=14):
      - 100% solid, hole-free dark-luxury Blackstone, Quartz & Gold Championship Concourse (r=44)
      - Player spawn at (0, 2, 0) facing NORTH straight toward the Grand Championship Stage!
      - Giant 3D Block-Sculpted Golden Championship Trophy Cup rising behind Stage at z=-29!
      - 4 Color-Coded Squad Staging Pavilions (Red NW, Blue NE, Gold SW, Emerald SE)
      - Sweeping 12-Ribbed Esports Dome + Elevated VIP Viewing Balconies + Jumbotron Pillars!
    """
    c = VoxelCanvas(116, 56, 116, y_origin=14)
    c.add_floating_underside(46.0, 14, ["deepslate", "polished_blackstone", "tuff", "stone"], seed=1101)

    c.disk(45, 0, "deepslate_bricks")
    c.disk(44, 1, ["polished_blackstone_bricks", "deepslate_tiles", "polished_blackstone"], seed=1102)
    c.disk(33, 1, ["quartz_bricks", "smooth_quartz", "calcite"], seed=1103)
    c.disk(16, 1, ["polished_blackstone", "polished_blackstone_bricks"], seed=1104)

    # RED (West) vs BLUE (East) Championship Pro Floor Wings
    for dx in range(-36, 37):
        for dz in range(-5, 6):
            if abs(dx) >= 8:
                is_edge = abs(dz) == 5
                if dx < 0:
                    blk = "gold_block" if is_edge else ("red_wool" if abs(dz) <= 2 else "red_terracotta")
                else:
                    blk = "gold_block" if is_edge else ("blue_wool" if abs(dz) <= 2 else "blue_terracotta")
                c.rel_put(dx, 1, dz, blk)

    # Central Illuminated Gold & Diamond VS Medallion (spawn at 0, 2, 0)
    c.disk(8, 1, "gold_block")
    c.disk(6, 1, "quartz_bricks")
    c.disk(3, 1, "diamond_block")
    c.rel_put(0, 1, 0, "sea_lantern")
    for ox, oz in ((-6, 0), (6, 0), (0, -6), (0, 6)):
        c.rel_put(ox, 1, oz, "sea_lantern")

    # 4 Illuminated Team Staging Pavilions (NW Red, NE Blue, SW Gold, SE Emerald)
    alcoves = [
        (-24, -24, "red_wool", "red_stained_glass", "red_nether_bricks"),
        (24, -24, "blue_wool", "blue_stained_glass", "prismarine_bricks"),
        (-24, 24, "yellow_concrete", "yellow_stained_glass", "gold_block"),
        (24, 24, "lime_concrete", "cyan_stained_glass", "prismarine_bricks"),
    ]
    for ax, az, carpet, glass, accent in alcoves:
        for ox in range(-6, 7):
            for oz in range(-6, 7):
                edge = max(abs(ox), abs(oz))
                c.rel_put(ax + ox, 1, az + oz, accent if edge == 6 else ("quartz_bricks" if edge == 5 else carpet))
                if edge <= 4:
                    c.rel_put(ax + ox, 2, az + oz, "quartz_slab[type=bottom]" if edge == 4 else carpet)
        c.rel_put(ax, 2, az, "sea_lantern")
        for sx in (-6, 6):
            for sz in (-6, 6):
                c.pillar(ax + sx, az + sz, 2, 11, ["quartz_pillar", accent], 0)
                c.rel_put(ax + sx, 12, az + sz, "gold_block")
                c.rel_put(ax + sx, 13, az + sz, "sea_lantern")
        for s in range(-6, 7):
            c.rel_put(ax + s, 11, az - 6, glass if abs(s) <= 4 else accent)
            c.rel_put(ax + s, 11, az + 6, glass if abs(s) <= 4 else accent)
            c.rel_put(ax - 6, 11, az + s, glass if abs(s) <= 4 else accent)
            c.rel_put(ax + 6, 11, az + s, glass if abs(s) <= 4 else accent)

    # --- Grand Esports Championship North Stage & Sculpted Giant Trophy Cup (z = -18..-32) ---
    c.fill_box(-17, 2, -30, 17, 2, -18, "polished_blackstone_bricks")
    c.fill_box(-16, 2, -29, 16, 2, -19, "quartz_bricks")
    for x in range(-15, 16):
        c.rel_put(x, 2, -18, "gold_block" if x % 2 == 0 else "sea_lantern")
    for sx in (-17, 17):
        c.pillar(sx, -27, 2, 23, ["quartz_pillar", "polished_blackstone_bricks"], 2, seed=1110)
        for y in range(6, 20):
            c.rel_put(sx, y, -25, "cyan_stained_glass")
        c.rel_put(sx, 24, -27, "gold_block")
        c.rel_put(sx, 25, -27, "sea_lantern")
        c.add_brazier(sx, 3, -19, "gold_block", "soul_campfire[lit=true]")
    c.add_curved_arch(-17, 22, -27, 17, 22, -27, 34, ["gold_block", "quartz_bricks"], 1)

    # Giant 22-Block Sculpted 3D Golden Championship Trophy Cup centered on North Stage (0, 3..25, -27)!
    c.fill_box(-4, 3, -29, 4, 5, -25, "polished_blackstone_bricks")
    c.fill_box(-3, 6, -28, 3, 6, -26, "gold_block")
    # Trophy stem
    c.pillar(0, -27, 7, 12, "gold_block", 1)
    # Flared Golden Trophy Cup Bowl (y=13..21)
    for step in range(9):
        rad_t = 2 + step // 3
        yy = 13 + step
        for ox in range(-rad_t, rad_t + 1):
            for oz in range(-rad_t, rad_t + 1):
                if abs(ox) == rad_t or abs(oz) == rad_t or step == 0:
                    c.rel_put(ox, yy, -27 + oz, "gold_block" if (step + ox) % 2 == 0 else "yellow_concrete")
    # Trophy handles (left & right golden arcs)
    for sign in (-1, 1):
        for y in range(15, 20):
            c.rel_put(sign * 6, y, -27, "gold_block")
        c.rel_put(sign * 5, 20, -27, "gold_block")
        c.rel_put(sign * 5, 14, -27, "gold_block")
    # Glowing Diamond Star hovering inside the Trophy Cup
    c.fill_box(-1, 22, -28, 1, 24, -26, "cyan_stained_glass")
    c.rel_put(0, 23, -27, "sea_lantern")

    # Outer Championship Perimeter Balustrade + 12 Soaring Marble/Blackstone Columns + Ribbed Esports Dome!
    for deg in range(0, 360, 2):
        rad = math.radians(deg)
        dx, dz = round(43.0 * math.cos(rad)), round(43.0 * math.sin(rad))
        c.rel_put(dx, 2, dz, "polished_blackstone_brick_wall")
        if deg % 30 == 0:
            c.pillar(dx, dz, 2, 22, ["quartz_pillar", "polished_blackstone_bricks"], 1, seed=1115)
            c.rel_put(dx, 23, dz, "gold_block")
            c.rel_put(dx, 24, dz, "sea_lantern")
            c.add_curved_arch(dx, 22, dz, round(13 * math.cos(rad)), 36, round(13 * math.sin(rad)), 38, ["quartz_bricks", "gold_block"], 0)

    c.disk(14, 36, "gold_block", 12)
    c.disk(12, 36, "cyan_stained_glass", 9)
    for sx in (-13, 13):
        for sz in (-11, 11):
            c.add_hanging_chandelier(sx, sz, 33, 7, "gold_block", "quartz_bricks", "soul_lantern[hanging=true]")

    c.clear_cylinder(0, 0, 2, 16, 7.0)
    return c


# ---------------------------------------------------------------------------
# Complete 3-Theme-Per-Mode Palette Library (24 Distinct Pro PvP Themes!)
# ---------------------------------------------------------------------------

THEMES: dict[str, ArenaTheme] = {
    # --- NethPot (3 Themes) ---
    "nethpot_1": ArenaTheme(
        archetype="cathedral",
        floor_pal=["polished_blackstone_bricks", "polished_blackstone", "cracked_polished_blackstone_bricks", "deepslate_tiles"],
        inner_pal=["polished_blackstone", "polished_blackstone_bricks", "deepslate_bricks"],
        accent_ring="red_nether_bricks", cross_blk="gilded_blackstone", center_blk="red_nether_bricks", center_core="shroomlight",
        wall_pal=["blackstone", "polished_blackstone_bricks", "deepslate_bricks", "basalt"],
        trim_blk="red_nether_bricks", pillar_blk="polished_blackstone_bricks",
        glass_a="red_stained_glass", glass_b="orange_stained_glass",
        roof_blk="red_nether_bricks", rail_blk="polished_blackstone_brick_wall",
        slab_blk="polished_blackstone_brick_slab[type=bottom]", light_blk="soul_lantern[hanging=true]", glow_blk="shroomlight",
        brazier_fire="soul_campfire[lit=true]", seed=11,
    ),
    "nethpot_2": ArenaTheme(
        archetype="inferno",
        floor_pal=["deepslate_tiles", "basalt", "polished_basalt", "polished_blackstone"],
        inner_pal=["polished_blackstone_bricks", "deepslate_tiles", "blackstone"],
        accent_ring="orange_terracotta", cross_blk="red_nether_bricks", center_blk="gold_block", center_core="shroomlight",
        wall_pal=["basalt", "blackstone", "red_nether_bricks", "deepslate_bricks"],
        trim_blk="gold_block", pillar_blk="red_nether_bricks",
        glass_a="orange_stained_glass", glass_b="black_stained_glass",
        roof_blk="nether_bricks", rail_blk="red_nether_brick_wall",
        slab_blk="red_nether_brick_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="shroomlight",
        wall_liquid="lava", brazier_fire="campfire[lit=true]", seed=12,
    ),
    "nethpot_3": ArenaTheme(
        archetype="cathedral",
        floor_pal=["deepslate_bricks", "polished_deepslate", "polished_blackstone_bricks", "tuff_bricks"],
        inner_pal=["polished_blackstone", "deepslate_tiles", "polished_deepslate"],
        accent_ring="warped_planks", cross_blk="cyan_terracotta", center_blk="diamond_block", center_core="sea_lantern",
        wall_pal=["deepslate_bricks", "blackstone", "warped_nylium", "polished_blackstone_bricks"],
        trim_blk="warped_planks", pillar_blk="deepslate_bricks",
        glass_a="cyan_stained_glass", glass_b="light_blue_stained_glass",
        roof_blk="dark_prismarine", rail_blk="deepslate_brick_wall",
        slab_blk="deepslate_brick_slab[type=bottom]", light_blk="soul_lantern[hanging=true]", glow_blk="sea_lantern",
        brazier_fire="soul_campfire[lit=true]", seed=13,
    ),

    # --- Axe & Shield (3 Themes) ---
    "axe_1": ArenaTheme(
        archetype="fortress",
        floor_pal=["stone_bricks", "polished_andesite", "cracked_stone_bricks", "andesite"],
        inner_pal=["polished_tuff", "tuff_bricks", "polished_andesite"],
        accent_ring="deepslate_bricks", cross_blk="deepslate_tiles", center_blk="iron_block", center_core="sea_lantern",
        wall_pal=["deepslate_bricks", "stone_bricks", "tuff_bricks", "deepslate_tiles"],
        trim_blk="dark_oak_planks", pillar_blk="deepslate_bricks",
        glass_a="blue_stained_glass", glass_b="light_blue_stained_glass",
        roof_blk="deepslate_tiles", rail_blk="deepslate_brick_wall",
        slab_blk="deepslate_brick_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="glowstone",
        brazier_fire="campfire[lit=true]", seed=21,
    ),
    "axe_2": ArenaTheme(
        archetype="fortress",
        floor_pal=["spruce_planks", "stripped_spruce_log", "cobblestone", "polished_andesite"],
        inner_pal=["spruce_planks", "oak_planks", "stripped_spruce_log"],
        accent_ring="dark_oak_planks", cross_blk="polished_deepslate", center_blk="gold_block", center_core="glowstone",
        wall_pal=["spruce_planks", "stripped_dark_oak_log", "cobblestone", "deepslate_bricks"],
        trim_blk="gold_block", pillar_blk="dark_oak_log",
        glass_a="yellow_stained_glass", glass_b="orange_stained_glass",
        roof_blk="dark_oak_planks", rail_blk="spruce_fence",
        slab_blk="spruce_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="shroomlight",
        brazier_fire="campfire[lit=true]", seed=22,
    ),
    "axe_3": ArenaTheme(
        archetype="cathedral",
        floor_pal=["calcite", "polished_diorite", "stone_bricks", "polished_andesite"],  # 100% NON-SLIPPERY!
        inner_pal=["polished_diorite", "calcite", "quartz_bricks"],
        accent_ring="deepslate_tiles", cross_blk="prismarine_bricks", center_blk="diamond_block", center_core="sea_lantern",
        wall_pal=["deepslate_bricks", "packed_ice", "stone_bricks", "snow_block"],
        trim_blk="prismarine_bricks", pillar_blk="deepslate_bricks",
        glass_a="light_blue_stained_glass", glass_b="white_stained_glass",
        roof_blk="blue_ice", rail_blk="deepslate_tile_wall",
        slab_blk="deepslate_tile_slab[type=bottom]", light_blk="soul_lantern[hanging=true]", glow_blk="sea_lantern",
        brazier_fire="soul_campfire[lit=true]", seed=23,
    ),

    # --- Build UHC (3 Themes) ---
    "buhc_1": ArenaTheme(
        archetype="valley",
        floor_pal=["grass_block", "grass_block", "moss_block", "grass_block"],
        inner_pal=["grass_block", "moss_block", "coarse_dirt", "grass_block"],
        accent_ring="stone_bricks", cross_blk="oak_planks", center_blk="polished_andesite", center_core="glowstone",
        wall_pal=["stone", "andesite", "cobblestone", "mossy_cobblestone"],
        trim_blk="stripped_oak_log", pillar_blk="oak_log",
        glass_a="white_stained_glass", glass_b="lime_stained_glass",
        roof_blk="grass_block", rail_blk="oak_fence",
        slab_blk="spruce_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="glowstone",
        tree_log="oak_log", tree_leaf="oak_leaves", wall_liquid="water", seed=31,
    ),
    "buhc_2": ArenaTheme(
        archetype="valley",
        floor_pal=["smooth_sandstone", "sandstone", "cut_sandstone", "smooth_sandstone"],
        inner_pal=["smooth_sandstone", "cut_sandstone", "terracotta"],
        accent_ring="red_sandstone", cross_blk="orange_terracotta", center_blk="gold_block", center_core="glowstone",
        wall_pal=["sandstone", "smooth_sandstone", "terracotta", "orange_terracotta", "red_sandstone"],
        trim_blk="chiseled_sandstone", pillar_blk="cut_sandstone",
        glass_a="yellow_stained_glass", glass_b="orange_stained_glass",
        roof_blk="sandstone", rail_blk="sandstone_wall",
        slab_blk="smooth_sandstone_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="shroomlight",
        tree_log="jungle_log", tree_leaf="jungle_leaves", tree_palm=True, wall_liquid="water", seed=32,
    ),
    "buhc_3": ArenaTheme(
        archetype="valley",
        floor_pal=["grass_block", "podzol", "coarse_dirt", "moss_block"],
        inner_pal=["grass_block", "moss_block", "podzol"],
        accent_ring="spruce_planks", cross_blk="stripped_spruce_log", center_blk="cobblestone", center_core="glowstone",
        wall_pal=["deepslate", "tuff", "stone", "andesite"],
        trim_blk="stripped_spruce_log", pillar_blk="spruce_log",
        glass_a="light_blue_stained_glass", glass_b="white_stained_glass",
        roof_blk="snow_block", rail_blk="spruce_fence",
        slab_blk="spruce_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="glowstone",
        tree_log="spruce_log", tree_leaf="spruce_leaves", tree_pine=True, seed=33,
    ),

    # --- Sword (3 Themes) ---
    "sword_1": ArenaTheme(
        archetype="colosseum",
        floor_pal=["smooth_sandstone", "sandstone", "cut_sandstone", "stripped_birch_wood"],
        inner_pal=["smooth_sandstone", "cut_sandstone", "quartz_bricks"],
        accent_ring="gold_block", cross_blk="quartz_bricks", center_blk="gold_block", center_core="sea_lantern",
        wall_pal=["quartz_bricks", "smooth_quartz", "smooth_sandstone", "chiseled_quartz_block"],
        trim_blk="gold_block", pillar_blk="quartz_pillar",
        glass_a="yellow_stained_glass", glass_b="white_stained_glass",
        roof_blk="smooth_quartz", rail_blk="sandstone_wall",
        slab_blk="quartz_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="sea_lantern",
        brazier_fire="campfire[lit=true]", seed=41,
    ),
    "sword_2": ArenaTheme(
        archetype="dojo",
        floor_pal=["calcite", "smooth_quartz", "polished_diorite", "stripped_birch_wood"],
        inner_pal=["bamboo_mosaic", "oak_planks", "stripped_birch_wood"],
        accent_ring="crimson_planks", cross_blk="dark_oak_planks", center_blk="red_wool", center_core="shroomlight",
        wall_pal=["calcite", "white_terracotta", "dark_oak_planks", "cherry_planks"],
        trim_blk="crimson_planks", pillar_blk="dark_oak_log",
        glass_a="pink_stained_glass", glass_b="white_stained_glass",
        roof_blk="deepslate_tiles", rail_blk="cherry_fence",
        slab_blk="cherry_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="shroomlight",
        tree_log="cherry_log", tree_leaf="cherry_leaves", seed=42,
    ),
    "sword_3": ArenaTheme(
        archetype="colosseum",
        floor_pal=["quartz_bricks", "smooth_quartz", "calcite", "chiseled_quartz_block"],
        inner_pal=["smooth_quartz", "quartz_bricks", "gold_block"],
        accent_ring="cyan_terracotta", cross_blk="gold_block", center_blk="diamond_block", center_core="sea_lantern",
        wall_pal=["quartz_bricks", "smooth_quartz", "quartz_pillar", "calcite"],
        trim_blk="gold_block", pillar_blk="quartz_pillar",
        glass_a="cyan_stained_glass", glass_b="light_blue_stained_glass",
        roof_blk="gold_block", rail_blk="quartz_slab[type=bottom]",
        slab_blk="quartz_slab[type=bottom]", light_blk="soul_lantern[hanging=true]", glow_blk="sea_lantern",
        seed=43,
    ),

    # --- UHC (3 Themes) ---
    "uhc_1": ArenaTheme(
        archetype="valley",
        floor_pal=["grass_block", "podzol", "coarse_dirt", "moss_block"],
        inner_pal=["grass_block", "moss_block", "grass_block"],
        accent_ring="cobblestone", cross_blk="mossy_cobblestone", center_blk="calcite", center_core="glowstone",
        wall_pal=["deepslate", "tuff", "stone", "andesite"],
        trim_blk="stripped_spruce_log", pillar_blk="spruce_log",
        glass_a="light_blue_stained_glass", glass_b="white_stained_glass",
        roof_blk="snow_block", rail_blk="spruce_fence",
        slab_blk="spruce_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="sea_lantern",
        tree_log="spruce_log", tree_leaf="spruce_leaves", tree_pine=True, seed=51,
    ),
    "uhc_2": ArenaTheme(
        archetype="valley",
        floor_pal=["grass_block", "coarse_dirt", "terracotta", "grass_block"],
        inner_pal=["smooth_red_sandstone", "orange_terracotta", "coarse_dirt"],
        accent_ring="acacia_planks", cross_blk="red_sandstone", center_blk="gold_block", center_core="shroomlight",
        wall_pal=["terracotta", "red_terracotta", "orange_terracotta", "red_sandstone"],
        trim_blk="stripped_acacia_log", pillar_blk="acacia_log",
        glass_a="orange_stained_glass", glass_b="yellow_stained_glass",
        roof_blk="red_terracotta", rail_blk="acacia_fence",
        slab_blk="acacia_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="shroomlight",
        tree_log="acacia_log", tree_leaf="acacia_leaves", seed=52,
    ),
    "uhc_3": ArenaTheme(
        archetype="valley",
        floor_pal=["moss_block", "grass_block", "mossy_stone_bricks", "stone_bricks"],
        inner_pal=["stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks"],
        accent_ring="chiseled_stone_bricks", cross_blk="mossy_cobblestone", center_blk="emerald_block", center_core="glowstone",
        wall_pal=["mossy_stone_bricks", "stone_bricks", "mossy_cobblestone", "jungle_log"],
        trim_blk="chiseled_stone_bricks", pillar_blk="mossy_stone_bricks",
        glass_a="lime_stained_glass", glass_b="green_stained_glass",
        roof_blk="moss_block", rail_blk="mossy_stone_brick_wall",
        slab_blk="mossy_stone_brick_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="glowstone",
        tree_log="jungle_log", tree_leaf="jungle_leaves", wall_liquid="water", seed=53,
    ),

    # --- Crystal Flat (3 Themes — ALL Blast-Proof Bedrock Subfloor!) ---
    "crystal_1": ArenaTheme(
        archetype="crystal",
        floor_pal=["end_stone_bricks", "end_stone_bricks", "end_stone", "obsidian"],
        inner_pal=["end_stone_bricks", "obsidian", "end_stone_bricks"],
        accent_ring="obsidian", cross_blk="purpur_block", center_blk="amethyst_block", center_core="crying_obsidian",
        wall_pal=["obsidian", "purpur_block", "end_stone_bricks", "crying_obsidian"],
        trim_blk="purpur_pillar", pillar_blk="obsidian",
        glass_a="purple_stained_glass", glass_b="magenta_stained_glass",
        roof_blk="amethyst_block", rail_blk="end_stone_brick_wall",
        slab_blk="purpur_slab[type=bottom]", light_blk="end_rod[facing=down]", glow_blk="sea_lantern",
        subfloor="bedrock", seed=61,
    ),
    "crystal_2": ArenaTheme(
        archetype="cyber",
        floor_pal=["obsidian", "polished_blackstone_bricks", "deepslate_tiles", "obsidian"],
        inner_pal=["obsidian", "crying_obsidian", "polished_blackstone_bricks"],
        accent_ring="crying_obsidian", cross_blk="amethyst_block", center_blk="obsidian", center_core="amethyst_block",
        wall_pal=["obsidian", "blackstone", "deepslate_bricks", "crying_obsidian"],
        trim_blk="amethyst_block", pillar_blk="obsidian",
        glass_a="magenta_stained_glass", glass_b="purple_stained_glass",
        roof_blk="amethyst_block", rail_blk="polished_blackstone_brick_wall",
        slab_blk="polished_blackstone_brick_slab[type=bottom]", light_blk="end_rod[facing=down]", glow_blk="shroomlight",
        subfloor="bedrock", seed=62,
    ),
    "crystal_3": ArenaTheme(
        archetype="crystal",
        floor_pal=["quartz_bricks", "polished_diorite", "obsidian", "smooth_quartz"],
        inner_pal=["quartz_bricks", "calcite", "obsidian"],
        accent_ring="amethyst_block", cross_blk="obsidian", center_blk="purpur_block", center_core="sea_lantern",
        wall_pal=["quartz_bricks", "amethyst_block", "purpur_block", "obsidian"],
        trim_blk="amethyst_block", pillar_blk="quartz_pillar",
        glass_a="purple_stained_glass", glass_b="pink_stained_glass",
        roof_blk="amethyst_block", rail_blk="quartz_slab[type=bottom]",
        slab_blk="quartz_slab[type=bottom]", light_blk="end_rod[facing=down]", glow_blk="sea_lantern",
        subfloor="bedrock", seed=63,
    ),

    # --- SMP (3 Themes) ---
    "smp_1": ArenaTheme(
        archetype="cathedral",
        floor_pal=["stone_bricks", "mossy_stone_bricks", "cracked_stone_bricks", "polished_andesite"],
        inner_pal=["stone_bricks", "polished_andesite", "chiseled_stone_bricks"],
        accent_ring="red_terracotta", cross_blk="blue_terracotta", center_blk="gold_block", center_core="sea_lantern",
        wall_pal=["stone_bricks", "mossy_stone_bricks", "deepslate_bricks", "cobblestone"],
        trim_blk="gold_block", pillar_blk="stone_bricks",
        glass_a="red_stained_glass", glass_b="blue_stained_glass",
        roof_blk="deepslate_tiles", rail_blk="mossy_stone_brick_wall",
        slab_blk="deepslate_tile_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="glowstone",
        seed=71,
    ),
    "smp_2": ArenaTheme(
        archetype="fortress",
        floor_pal=["oak_planks", "spruce_planks", "polished_andesite", "stone_bricks"],
        inner_pal=["oak_planks", "stripped_oak_log", "spruce_planks"],
        accent_ring="prismarine_bricks", cross_blk="dark_prismarine", center_blk="gold_block", center_core="sea_lantern",
        wall_pal=["prismarine_bricks", "oak_planks", "stone_bricks", "dark_prismarine"],
        trim_blk="stripped_oak_log", pillar_blk="oak_log",
        glass_a="cyan_stained_glass", glass_b="blue_stained_glass",
        roof_blk="dark_prismarine", rail_blk="oak_fence",
        slab_blk="oak_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="sea_lantern",
        wall_liquid="water", seed=72,
    ),
    "smp_3": ArenaTheme(
        archetype="fortress",
        floor_pal=["tuff_bricks", "polished_tuff", "deepslate_bricks", "polished_andesite"],
        inner_pal=["polished_tuff", "tuff_bricks", "waxed_copper_block"],
        accent_ring="waxed_oxidized_copper", cross_blk="waxed_copper_block", center_blk="waxed_copper_block", center_core="shroomlight",
        wall_pal=["tuff_bricks", "deepslate_bricks", "waxed_weathered_copper", "waxed_copper_block"],
        trim_blk="waxed_oxidized_copper", pillar_blk="waxed_copper_block",
        glass_a="orange_stained_glass", glass_b="cyan_stained_glass",
        roof_blk="waxed_oxidized_copper", rail_blk="tuff_brick_wall",
        slab_blk="tuff_brick_slab[type=bottom]", light_blk="lantern[hanging=true]", glow_blk="shroomlight",
        seed=73,
    ),

    # --- Diamond Pot (3 Themes — ALL 100% NON-SLIPPERY Combat Floors!) ---
    "diapot_1": ArenaTheme(
        archetype="cathedral",
        floor_pal=["quartz_bricks", "polished_diorite", "smooth_quartz", "prismarine_bricks"],
        inner_pal=["quartz_bricks", "smooth_quartz", "calcite"],
        accent_ring="prismarine_bricks", cross_blk="cyan_terracotta", center_blk="diamond_block", center_core="sea_lantern",
        wall_pal=["prismarine_bricks", "quartz_bricks", "dark_prismarine", "packed_ice"],
        trim_blk="prismarine_bricks", pillar_blk="quartz_pillar",
        glass_a="cyan_stained_glass", glass_b="light_blue_stained_glass",
        roof_blk="dark_prismarine", rail_blk="prismarine_wall",
        slab_blk="quartz_slab[type=bottom]", light_blk="soul_lantern[hanging=true]", glow_blk="sea_lantern",
        seed=81,
    ),
    "diapot_2": ArenaTheme(
        archetype="cathedral",
        floor_pal=["calcite", "smooth_quartz", "polished_diorite", "snow_block"],  # ZERO ice!
        inner_pal=["smooth_quartz", "calcite", "quartz_bricks"],
        accent_ring="light_blue_concrete", cross_blk="cyan_concrete", center_blk="diamond_block", center_core="sea_lantern",
        wall_pal=["packed_ice", "blue_ice", "quartz_bricks", "snow_block"],
        trim_blk="quartz_bricks", pillar_blk="quartz_pillar",
        glass_a="light_blue_stained_glass", glass_b="white_stained_glass",
        roof_blk="blue_ice", rail_blk="quartz_slab[type=bottom]",
        slab_blk="quartz_slab[type=bottom]", light_blk="soul_lantern[hanging=true]", glow_blk="sea_lantern",
        seed=82,
    ),
    "diapot_3": ArenaTheme(
        archetype="cyber",
        floor_pal=["deepslate_tiles", "polished_deepslate", "polished_blackstone_bricks", "deepslate_bricks"],
        inner_pal=["polished_deepslate", "deepslate_tiles", "polished_blackstone"],
        accent_ring="cyan_concrete", cross_blk="light_blue_concrete", center_blk="diamond_block", center_core="sea_lantern",
        wall_pal=["deepslate_tiles", "polished_blackstone_bricks", "black_concrete", "deepslate_bricks"],
        trim_blk="cyan_concrete", pillar_blk="deepslate_tiles",
        glass_a="cyan_stained_glass", glass_b="magenta_stained_glass",
        roof_blk="cyan_concrete", rail_blk="deepslate_tile_wall",
        slab_blk="deepslate_tile_slab[type=bottom]", light_blk="soul_lantern[hanging=true]", glow_blk="sea_lantern",
        seed=83,
    ),
}


def _skybox_for_theme(th: ArenaTheme) -> dict[str, str]:
    return dict(
        frame_blk=th.pillar_blk,
        trim_blk=th.trim_blk,
        center_blk=th.center_blk,
        floor_glass=th.glass_a,
        wall_glass=th.glass_b,
        roof_slab=th.slab_blk,
        light_blk=th.light_blk,
        glow_blk=th.glow_blk,
    )


# ---------------------------------------------------------------------------
# Full 51-Arena Roster (27 Main/FFA + 24 Dedicated 1v1 Duels) — ZERO OVERLAP!
# ---------------------------------------------------------------------------

MAIN_ARENA_SPECS = [
    # (id, group, kit, display, px, py, pz, theme_or_pit, is_pit)
    # --- Row 1 (Z = 0): Signature Primary Arenas (preserves all original IDs!) ---
    ("nethpot", "nethpot", "nethpot", "NethPot - Obsidian Cathedral", 0, 80, 0, "nethpot_1", False),
    ("axe-shield", "axe-shield", "axe-shield", "Axe & Shield - Ironkeep Bastion", 300, 80, 0, "axe_1", False),
    ("build-uhc", "build-uhc", "build-uhc", "Build UHC - Emerald Meadow", 600, 80, 0, "buhc_1", False),
    ("sword", "sword", "sword", "Sword - Grand Colosseum", 900, 80, 0, "sword_1", False),
    ("uhc", "uhc", "uhc", "UHC - Alpine Timber Valley", 1200, 80, 0, "uhc_1", False),
    ("crystal", "crystal", "crystal", "Crystal - End Rift Sanctum", 1600, 80, 0, "crystal_1", False),
    ("smp", "smp", "smp", "SMP - Royal Citadel Plaza", 1900, 80, 0, "smp_1", False),
    ("diamond-pot", "diamond-pot", "diamond-pot", "Diamond Pot - Atlantis Palace", 2200, 80, 0, "diapot_1", False),
    ("crystal-ffa", "crystal-ffa", "crystal", "Crystal Terrain - Emerald Bedrock Pit", 2500, 66, 0, "emerald", True),

    # --- Row 2 (Z = 300): Variant 2 Arenas (Completely Distinct Visual Themes!) ---
    ("nethpot-inferno", "nethpot", "nethpot", "NethPot - Crimson Basalt Fortress", 0, 80, 300, "nethpot_2", False),
    ("axe-shield-viking", "axe-shield", "axe-shield", "Axe & Shield - Valhalla Mead Hall", 300, 80, 300, "axe_2", False),
    ("build-uhc-oasis", "build-uhc", "build-uhc", "Build UHC - Sunburst Oasis", 600, 80, 300, "buhc_2", False),
    ("sword-sakura", "sword", "sword", "Sword - Imperial Sakura Dojo", 900, 80, 300, "sword_2", False),
    ("uhc-savanna", "uhc", "uhc", "UHC - Golden Savanna Canyon", 1200, 80, 300, "uhc_2", False),
    ("crystal-void", "crystal", "crystal", "Crystal - Obsidian Monolith Ring", 1600, 80, 300, "crystal_2", False),
    ("smp-harbor", "smp", "smp", "SMP - Grand Harbor Courtyard", 1900, 80, 300, "smp_2", False),
    ("diamond-pot-glacier", "diamond-pot", "diamond-pot", "Diamond Pot - Crystal Glacier Hall", 2200, 80, 300, "diapot_2", False),
    ("crystal-ffa-mesa", "crystal-ffa", "crystal", "Crystal Terrain - Red Mesa Bedrock Pit", 2500, 66, 300, "mesa", True),

    # --- Row 3 (Z = 600): Variant 3 Arenas (Third Distinct Theme for Every Mode!) ---
    ("nethpot-sanctum", "nethpot", "nethpot", "NethPot - Soulflame Sanctum", 0, 80, 600, "nethpot_3", False),
    ("axe-shield-citadel", "axe-shield", "axe-shield", "Axe & Shield - Frosthold Citadel", 300, 80, 600, "axe_3", False),
    ("build-uhc-taiga", "build-uhc", "build-uhc", "Build UHC - Nordic Pine Basin", 600, 80, 600, "buhc_3", False),
    ("sword-olympus", "sword", "sword", "Sword - Olympus Marble Temple", 900, 80, 600, "sword_3", False),
    ("uhc-ruins", "uhc", "uhc", "UHC - Jungle Temple Ruins", 1200, 80, 600, "uhc_3", False),
    ("crystal-aether", "crystal", "crystal", "Crystal - Amethyst Astral Dome", 1600, 80, 600, "crystal_3", False),
    ("smp-foundry", "smp", "smp", "SMP - Copper Steampunk Foundry", 1900, 80, 600, "smp_3", False),
    ("diamond-pot-cyber", "diamond-pot", "diamond-pot", "Diamond Pot - Neon Prism Arena", 2200, 80, 600, "diapot_3", False),
    ("crystal-ffa-frost", "crystal-ffa", "crystal", "Crystal Terrain - Arctic Tundra Pit", 2500, 66, 600, "frost", True),
]

DUEL_ARENA_SPECS = [
    # (id, group, kit, display, px, py, pz, theme_key)
    # --- Duel Row 1 (Z = -300): Signature 1v1 Arenas ---
    ("duel-nethpot", "duel-nethpot", "nethpot", "NethPot 1v1 - Obsidian Cathedral", 0, 80, -300, "nethpot_1"),
    ("duel-axe-shield", "duel-axe-shield", "axe-shield", "Axe & Shield 1v1 - Ironkeep Court", 300, 80, -300, "axe_1"),
    ("duel-build-uhc", "duel-build-uhc", "build-uhc", "Build UHC 1v1 - Emerald Glade", 600, 80, -300, "buhc_1"),
    ("duel-sword", "duel-sword", "sword", "Sword 1v1 - Roman Colosseum", 900, 80, -300, "sword_1"),
    ("duel-uhc", "duel-uhc", "uhc", "UHC 1v1 - Alpine Valley", 1200, 80, -300, "uhc_1"),
    ("duel-crystal", "duel-crystal", "crystal", "Crystal 1v1 - End Rift Pit", 1600, 80, -300, "crystal_1"),
    ("duel-smp", "duel-smp", "smp", "SMP 1v1 - Royal Square", 1900, 80, -300, "smp_1"),
    ("duel-diamond-pot", "duel-diamond-pot", "diamond-pot", "Diamond Pot 1v1 - Atlantis Court", 2200, 80, -300, "diapot_1"),

    # --- Duel Row 2 (Z = -600): Second Distinct 1v1 Theme per Kit ---
    ("duel-nethpot-2", "duel-nethpot", "nethpot", "NethPot 1v1 - Crimson Basalt Keep", 0, 80, -600, "nethpot_2"),
    ("duel-axe-shield-2", "duel-axe-shield", "axe-shield", "Axe & Shield 1v1 - Valhalla Ring", 300, 80, -600, "axe_2"),
    ("duel-build-uhc-2", "duel-build-uhc", "build-uhc", "Build UHC 1v1 - Sunburst Oasis", 600, 80, -600, "buhc_2"),
    ("duel-sword-2", "duel-sword", "sword", "Sword 1v1 - Imperial Sakura Dojo", 900, 80, -600, "sword_2"),
    ("duel-uhc-2", "duel-uhc", "uhc", "UHC 1v1 - Savanna Canyon", 1200, 80, -600, "uhc_2"),
    ("duel-crystal-2", "duel-crystal", "crystal", "Crystal 1v1 - Obsidian Monolith", 1600, 80, -600, "crystal_2"),
    ("duel-smp-2", "duel-smp", "smp", "SMP 1v1 - Harbor Dock", 1900, 80, -600, "smp_2"),
    ("duel-diamond-pot-2", "duel-diamond-pot", "diamond-pot", "Diamond Pot 1v1 - Frost Glacier", 2200, 80, -600, "diapot_2"),

    # --- Duel Row 3 (Z = -900): Third Distinct 1v1 Theme per Kit ---
    ("duel-nethpot-3", "duel-nethpot", "nethpot", "NethPot 1v1 - Soulflame Sanctum", 0, 80, -900, "nethpot_3"),
    ("duel-axe-shield-3", "duel-axe-shield", "axe-shield", "Axe & Shield 1v1 - Frosthold Bastion", 300, 80, -900, "axe_3"),
    ("duel-build-uhc-3", "duel-build-uhc", "build-uhc", "Build UHC 1v1 - Nordic Pine", 600, 80, -900, "buhc_3"),
    ("duel-sword-3", "duel-sword", "sword", "Sword 1v1 - Olympus Temple", 900, 80, -900, "sword_3"),
    ("duel-uhc-3", "duel-uhc", "uhc", "UHC 1v1 - Jungle Ruins", 1200, 80, -900, "uhc_3"),
    ("duel-crystal-3", "duel-crystal", "crystal", "Crystal 1v1 - Amethyst Dome", 1600, 80, -900, "crystal_3"),
    ("duel-smp-3", "duel-smp", "smp", "SMP 1v1 - Copper Foundry", 1900, 80, -900, "smp_3"),
    ("duel-diamond-pot-3", "duel-diamond-pot", "diamond-pot", "Diamond Pot 1v1 - Neon Prism", 2200, 80, -900, "diapot_3"),
]


# ---------------------------------------------------------------------------
# Strict Mathematical Validation (Zero Holes, Zero Hazards, Zero Overlaps!)
# ---------------------------------------------------------------------------

def verify_spawn(c: VoxelCanvas, dx: int, dy: int, dz: int, label: str) -> None:
    below = c.rel_get(dx, dy - 1, dz)
    if below in FORBIDDEN_FLOOR_BLOCKS:
        raise AssertionError(f"Unsafe floor ({below}) at {label} ({dx},{dy},{dz})")
    for check_y in (dy, dy + 1, dy + 2):
        blk = c.rel_get(dx, check_y, dz)
        if blk != "minecraft:air":
            raise AssertionError(f"Spawn blocked by {blk} at {label} ({dx},{check_y},{dz})")


def verify_hole_free_combat_floor(c: VoxelCanvas, arena_id: str, play_r: int, floor_y: int, deep_pit: bool) -> None:
    """Guarantees 100% hole-free, hazard-free, obstruction-free combat floor across the ENTIRE playable radius!"""
    r2 = play_r * play_r
    inner_clear_r2 = (play_r - 1) * (play_r - 1)
    for dz in range(-play_r, play_r + 1):
        for dx in range(-play_r, play_r + 1):
            d2 = dx * dx + dz * dz
            if d2 > r2:
                continue
            sub = c.rel_get(dx, 0, dz)
            if sub in FORBIDDEN_FLOOR_BLOCKS:
                raise AssertionError(f"{arena_id} has subfloor hole ({sub}) at dx={dx}, dz={dz}")
            if deep_pit:
                if sub != "minecraft:bedrock":
                    raise AssertionError(f"{arena_id} must have bedrock at y=0, got {sub} at ({dx},{dz})")
                for y in range(1, floor_y + 1):
                    blk = c.rel_get(dx, y, dz)
                    if blk in FORBIDDEN_FLOOR_BLOCKS:
                        raise AssertionError(f"{arena_id} deep pit hole/hazard ({blk}) at ({dx},{y},{dz})")
            else:
                blk = c.rel_get(dx, floor_y, dz)
                if blk in FORBIDDEN_FLOOR_BLOCKS:
                    raise AssertionError(f"{arena_id} combat floor hole/hazard ({blk}) at ({dx},{floor_y},{dz})")
            if d2 <= inner_clear_r2:
                for air_y in (floor_y + 1, floor_y + 2, floor_y + 3):
                    above = c.rel_get(dx, air_y, dz)
                    if above != "minecraft:air":
                        raise AssertionError(f"{arena_id} combat space obstructed by {above} at ({dx},{air_y},{dz})")


def ring_spawns(px: int, py: int, pz: int, r: int, count: int, dy: int = 2) -> list[dict]:
    pts = []
    for i in range(count):
        ang = (2.0 * math.pi * i) / count
        dx = round(r * math.cos(ang))
        dz = round(r * math.sin(ang))
        yaw = round(math.degrees(math.atan2(-dx, -dz)), 1)
        pts.append({"dx": dx, "dy": dy, "dz": dz, "x": px + dx + 0.5, "y": py + dy, "z": pz + dz + 0.5, "yaw": yaw})
    return pts


def write_arenas_yml(entries: list[dict]) -> None:
    lines = ["arenas:"]
    for e in entries:
        lines.append(f"  {e['id']}:")
        lines.append(f"    display-name: {e['display']}")
        lines.append(f"    group: {e['group']}")
        lines.append(f"    kit: {e['kit']}")
        lines.append(f"    schematic: {e['id']}.schem")
        lines.append("    paste:")
        lines.append(f"      x: {e['px']}")
        lines.append(f"      y: {e['py']}")
        lines.append(f"      z: {e['pz']}")
        lines.append("    bounds:")
        for k in ("min-x", "min-y", "min-z", "max-x", "max-y", "max-z", "combat-max-y", "playable-radius"):
            lines.append(f"      {k}: {e['bounds'][k]}")
        lines.append("    spawns:")
        for phase in ("wave1", "wave2", "final", "audience", "waiting"):
            pts = e["spawns"].get(phase, [])
            if not pts:
                lines.append(f"      {phase}: []")
                continue
            lines.append(f"      {phase}:")
            for sp in pts:
                lines.append(f"      - x: {sp['x']}")
                lines.append(f"        y: {sp['y']}")
                lines.append(f"        z: {sp['z']}")
                if "yaw" in sp:
                    lines.append(f"        yaw: {sp['yaw']}")
    with open(ARENAS_YML, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines) + "\n")


def main() -> None:
    for d in OUT_DIRS:
        os.makedirs(d, exist_ok=True)

    yml_entries: list[dict] = []
    all_boxes: list[tuple[str, int, int, int, int]] = []  # (name, min_x, max_x, min_z, max_z)

    # 1. Generate all 27 Grand Main / FFA Arenas (3 distinct themes per mode!)
    for arena_id, group, kit, display, px, py, pz, theme_ref, is_pit in MAIN_ARENA_SPECS:
        if is_pit:
            canvas = build_crystal_terrain_pit(theme_ref)
            skybox_y = 56
            spawn_dy = 16
            aud_dy = 29
            sky_theme = dict(
                frame_blk="obsidian", trim_blk="crying_obsidian", center_blk="amethyst_block",
                floor_glass="purple_stained_glass", wall_glass="magenta_stained_glass",
                roof_slab="deepslate_brick_slab[type=bottom]", light_blk="end_rod[facing=down]", glow_blk="sea_lantern",
            )
            if theme_ref == "mesa":
                sky_theme.update(trim_blk="red_sandstone", center_blk="gold_block", floor_glass="orange_stained_glass", wall_glass="red_stained_glass")
            elif theme_ref == "frost":
                sky_theme.update(frame_blk="prismarine_bricks", trim_blk="quartz_bricks", center_blk="diamond_block", floor_glass="light_blue_stained_glass", wall_glass="cyan_stained_glass")
        else:
            th = THEMES[theme_ref]
            canvas = build_themed_main_arena(th)
            skybox_y = 46
            spawn_dy = 2
            aud_dy = 13
            sky_theme = _skybox_for_theme(th)

        canvas.add_waiting_skybox(skybox_y, **sky_theme)

        play_r = 44
        verify_hole_free_combat_floor(canvas, arena_id, play_r, spawn_dy - 1, is_pit)

        w1 = ring_spawns(px, py, pz, 34, 16, dy=spawn_dy)
        w2 = ring_spawns(px, py, pz, 22, 8, dy=spawn_dy)
        fin = [
            {"dx": -14, "dy": spawn_dy, "dz": 0, "x": px - 14 + 0.5, "y": py + spawn_dy, "z": pz + 0.5, "yaw": -90.0},
            {"dx": 14, "dy": spawn_dy, "dz": 0, "x": px + 14 + 0.5, "y": py + spawn_dy, "z": pz + 0.5, "yaw": 90.0},
        ]
        aud_dz = -(play_r + 3)
        aud = [{"dx": 0, "dy": aud_dy, "dz": aud_dz, "x": px + 0.5, "y": py + aud_dy, "z": pz + aud_dz + 0.5, "yaw": 0.0}]
        wait = [{"dx": 0, "dy": skybox_y + 1, "dz": 0, "x": px + 0.5, "y": py + skybox_y + 1, "z": pz + 0.5, "yaw": 0.0}]

        for gname, grp in (("wave1", w1), ("wave2", w2), ("final", fin), ("audience", aud), ("waiting", wait)):
            for idx, sp in enumerate(grp):
                verify_spawn(canvas, sp["dx"], sp["dy"], sp["dz"], f"{arena_id}.{gname}[{idx}]")

        payload = canvas.encode()
        for out_dir in OUT_DIRS:
            with open(os.path.join(out_dir, f"{arena_id}.schem"), "wb") as f:
                f.write(payload)

        half_w = canvas.w // 2
        half_l = canvas.l // 2
        bounds = {
            "min-x": px - half_w - 2,
            "min-y": py - 1,
            "min-z": pz - half_l - 2,
            "max-x": px + half_w + 2,
            "max-y": py + canvas.h + 2,
            "max-z": pz + half_l + 2,
            "combat-max-y": py + (skybox_y - 8),
            "playable-radius": play_r,
        }
        all_boxes.append((arena_id, bounds["min-x"], bounds["max-x"], bounds["min-z"], bounds["max-z"]))
        yml_entries.append({
            "id": arena_id, "group": group, "kit": kit, "display": display,
            "px": px, "py": py, "pz": pz, "bounds": bounds,
            "spawns": {"wave1": w1, "wave2": w2, "final": fin, "audience": aud, "waiting": wait},
        })
        print(f"OK MAIN {arena_id:21s} | {canvas.w}x{canvas.h}x{canvas.l} | pal={len(canvas.palette):2d} | {len(payload):6d} B | 0 holes verified")

    # 2. Generate all 24 Dedicated 1v1 Duel Arenas (3 distinct themes per kit!)
    for duel_id, group, kit, display, px, py, pz, theme_key in DUEL_ARENA_SPECS:
        th = THEMES[theme_key]
        dc = build_themed_duel_arena(th)
        play_r = 27
        verify_hole_free_combat_floor(dc, duel_id, play_r, 1, False)

        fin = [
            {"dx": -16, "dy": 2, "dz": 0, "x": px - 16 + 0.5, "y": py + 2, "z": pz + 0.5, "yaw": -90.0},
            {"dx": 16, "dy": 2, "dz": 0, "x": px + 16 + 0.5, "y": py + 2, "z": pz + 0.5, "yaw": 90.0},
        ]
        w1 = ring_spawns(px, py, pz, 18, 6, dy=2)
        w2 = fin
        aud_dz = -(play_r + 2)
        aud = [{"dx": 0, "dy": 11, "dz": aud_dz, "x": px + 0.5, "y": py + 11, "z": pz + aud_dz + 0.5, "yaw": 0.0}]

        for gname, grp in (("wave1", w1), ("final", fin), ("audience", aud)):
            for idx, sp in enumerate(grp):
                verify_spawn(dc, sp["dx"], sp["dy"], sp["dz"], f"{duel_id}.{gname}[{idx}]")

        payload = dc.encode()
        for out_dir in OUT_DIRS:
            with open(os.path.join(out_dir, f"{duel_id}.schem"), "wb") as f:
                f.write(payload)

        half_w = dc.w // 2
        half_l = dc.l // 2
        bounds = {
            "min-x": px - half_w - 2,
            "min-y": py - 1,
            "min-z": pz - half_l - 2,
            "max-x": px + half_w + 2,
            "max-y": py + dc.h + 2,
            "max-z": pz + half_l + 2,
            "combat-max-y": py + 28,
            "playable-radius": play_r,
        }
        all_boxes.append((duel_id, bounds["min-x"], bounds["max-x"], bounds["min-z"], bounds["max-z"]))
        yml_entries.append({
            "id": duel_id, "group": group, "kit": kit, "display": display,
            "px": px, "py": py, "pz": pz, "bounds": bounds,
            "spawns": {"wave1": w1, "wave2": w2, "final": fin, "audience": aud, "waiting": []},
        })
        print(f"OK DUEL {duel_id:21s} | {dc.w}x{dc.h}x{dc.l} | pal={len(dc.palette):2d} | {len(payload):6d} B | 0 holes verified")

    # 3. Generate all 3 Flagship Grand Hubs
    hub_specs = [
        ("lobby", -400, 0, build_spawn_lobby, [
            (0, 2, 0, "lobby.spawn"),
            (-3, 3, -8, "lobby.npc.join_event"),
            (3, 3, -8, "lobby.npc.duel_queue"),
            (-8, 3, -5, "lobby.npc.warmup_ffa"),
            (8, 3, -5, "lobby.npc.leaderboards"),
            (22, 3, -18, "lobby.parkour.start"),
            (10, 20, -37, "lobby.parkour.finish"),
        ]),
        ("winner-podium", -600, 0, build_winner_podium, [
            (0, 5, -6, "winner-podium.first"),
            (-8, 4, -6, "winner-podium.second"),
            (8, 3, -6, "winner-podium.third"),
            (0, 2, 9, "winner-podium.crowd"),
        ]),
        ("tournament-lobby", -800, 0, build_tournament_lobby, [
            (0, 2, 0, "tournament-lobby.spawn"),
            (-24, 3, -24, "tournament-lobby.squad-red"),
            (24, 3, -24, "tournament-lobby.squad-blue"),
            (-24, 3, 24, "tournament-lobby.squad-gold"),
            (24, 3, 24, "tournament-lobby.squad-emerald"),
        ]),
    ]
    for hub_id, hx, hz, fn, checks in hub_specs:
        c = fn()
        for dx, dy, dz, lbl in checks:
            verify_spawn(c, dx, dy, dz, lbl)
        payload = c.encode()
        for out_dir in OUT_DIRS:
            with open(os.path.join(out_dir, f"{hub_id}.schem"), "wb") as f:
                f.write(payload)
        all_boxes.append((hub_id, hx - c.w // 2, hx + c.w // 2, hz - c.l // 2, hz + c.l // 2))
        print(f"OK HUB  {hub_id:21s} | {c.w}x{c.h}x{c.l} | pal={len(c.palette):2d} | {len(payload):6d} B | spawns verified")

    # 4. Mathematically verify ZERO bounding-box overlap across all 54 structures!
    for i in range(len(all_boxes)):
        n1, x1a, x1b, z1a, z1b = all_boxes[i]
        for j in range(i + 1, len(all_boxes)):
            n2, x2a, x2b, z2a, z2b = all_boxes[j]
            if x1a <= x2b and x1b >= x2a and z1a <= z2b and z1b >= z2a:
                raise AssertionError(f"BOUNDING BOX OVERLAP between {n1} and {n2}!")

    write_arenas_yml(yml_entries)
    print(f"\nSUCCESS: Generated {len(yml_entries)} arenas (27 Main/FFA + 24 Duels) + 3 Grand Hubs = {len(yml_entries) + 3} verified schematics!")
    print(f"Updated {ARENAS_YML}")


if __name__ == "__main__":
    main()
