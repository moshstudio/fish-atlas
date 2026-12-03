"""Bake side-view card thumbnails from the shipped GLBs.

Orientation matches GltfLoader.orientAndFit: head toward +X, camera on +Z.
Species without a GLB are skipped; the app falls back to FishSketch.
"""

from __future__ import annotations

import argparse
from pathlib import Path

import moderngl
import numpy as np
import trimesh
from PIL import Image
from scipy import ndimage

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "app" / "src" / "main" / "assets"
OUT = ASSETS / "thumbs"

# Same ids and head signs as SpecimenModels. ffish uses the med LOD.
MODELS = {
    "carp": ("models/lod/med/carp.glb", 1.0),
    "crucian": ("models/lod/med/crucian.glb", 1.0),
    "flounder": ("models/lod/med/flounder.glb", 1.0),
    "catfish": ("models/lod/med/catfish.glb", 1.0),
    "eel": ("models/lod/med/eel.glb", 1.0),
    "bass": ("models/lod/med/bass.glb", 1.0),
    "mandarin": ("models/lod/med/mandarin.glb", 1.0),
    "croaker": ("models/lod/med/croaker.glb", 1.0),
    "hairtail": ("models/lod/med/hairtail.glb", 1.0),
    "salmon": ("models/lod/med/salmon.glb", 1.0),
    "tuna": ("models/lod/med/tuna.glb", 1.0),
    "koi": ("models/koi.glb", 1.0),
    "clown": ("models/clown.glb", 1.0),
    "goldfish": ("models/goldfish.glb", -1.0),
}

WIDTH = 640
HEIGHT = 440

VERTEX = """
#version 330
in vec3 in_pos;
in vec3 in_nrm;
in vec3 in_col;
uniform vec2 uCenter;
uniform float uScale;
out vec3 v_col;
out vec3 v_nrm;
void main() {
    vec2 p = (in_pos.xy - uCenter) * uScale;
    gl_Position = vec4(p, in_pos.z, 1.0);
    v_col = in_col;
    v_nrm = in_nrm;
}
"""

FRAGMENT = """
#version 330
in vec3 v_col;
in vec3 v_nrm;
out vec4 frag;
void main() {
    vec3 n = normalize(v_nrm);
    vec3 light = normalize(vec3(0.25, 0.65, 0.72));
    float lambert = abs(dot(n, light));
    vec3 lit = v_col * (0.40 + 0.60 * lambert);
    frag = vec4(lit, 1.0);
}
"""


def rotate(values: np.ndarray, head_sign: float) -> np.ndarray:
    x = values[:, 0]
    y = values[:, 1]
    z = values[:, 2]
    return np.stack([z * head_sign, y, -x * head_sign], axis=1)


def vertex_albedo(mesh: trimesh.Trimesh) -> np.ndarray:
    visual = mesh.visual
    count = len(mesh.vertices)
    if isinstance(visual, trimesh.visual.texture.TextureVisuals) and visual.uv is not None:
        image = getattr(visual.material, "baseColorTexture", None)
        if image is not None:
            tex = np.asarray(image.convert("RGB"))
            th, tw = tex.shape[:2]
            uv = np.asarray(visual.uv, np.float64)
            px = np.clip((uv[:, 0] * (tw - 1)).astype(np.int32), 0, tw - 1)
            py = np.clip(((1.0 - uv[:, 1]) * (th - 1)).astype(np.int32), 0, th - 1)
            return tex[py, px].astype(np.float32) / 255.0
    colors = getattr(visual, "vertex_colors", None)
    if colors is not None and len(colors) == count:
        return np.asarray(colors[:, :3], np.float32) / 255.0
    return np.ones((count, 3), np.float32) * 0.72


def load_oriented(path: Path, head_sign: float) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    scene = trimesh.load(path, force="scene")
    positions = []
    normals = []
    colors = []
    for mesh in scene.dump(concatenate=False):
        if mesh.faces is None or len(mesh.faces) == 0:
            continue
        raw = np.asarray(mesh.vertices, np.float64)
        nrm = np.asarray(mesh.vertex_normals, np.float64)
        positions.append(rotate(raw, head_sign))
        normals.append(rotate(nrm, head_sign))
        colors.append(vertex_albedo(mesh))
        # Keep faces by expanding to non-indexed triangles.
        faces = np.asarray(mesh.faces)
        positions[-1] = positions[-1][faces].reshape(-1, 3)
        normals[-1] = normals[-1][faces].reshape(-1, 3)
        colors[-1] = colors[-1][faces].reshape(-1, 3)
    if not positions:
        raise RuntimeError(f"No triangles in {path}")
    pos = np.concatenate(positions).astype(np.float32)
    nrm = np.concatenate(normals).astype(np.float32)
    col = np.concatenate(colors).astype(np.float32)
    center = (pos.min(axis=0) + pos.max(axis=0)) * 0.5
    pos -= center
    span = float(np.ptp(pos, axis=0).max())
    if span > 1e-6:
        pos /= span
    length = np.linalg.norm(nrm, axis=1)
    length[length < 1e-8] = 1.0
    nrm /= length[:, None]
    return pos, nrm, col


def cleanup(image: Image.Image) -> Image.Image:
    """Drop stray fragments and close small cracks in the scan."""
    arr = np.array(image)
    mask = arr[:, :, 3] > 20
    labels, count = ndimage.label(mask)
    if count == 0:
        return image
    sizes = np.bincount(labels.ravel())
    sizes[0] = 0
    mask = labels == int(sizes.argmax())
    solid = ndimage.binary_closing(mask, iterations=1)
    solid = ndimage.binary_fill_holes(solid)
    color = arr[:, :, :3].astype(np.float32)
    weight = ndimage.uniform_filter(mask.astype(np.float32), size=9)
    blurred = ndimage.uniform_filter(color * mask[:, :, None], size=(9, 9, 1))
    weight = np.maximum(weight, 1e-3)[:, :, None]
    blurred = blurred / weight
    out = arr.copy()
    fill = solid & ~mask
    out[fill, :3] = np.clip(blurred[fill], 0, 255).astype(np.uint8)
    out[:, :, 3] = np.where(solid, 255, 0).astype(np.uint8)
    return Image.fromarray(out)


def render(ctx: moderngl.Context, fbo: moderngl.Framebuffer, program: moderngl.Program, pos, nrm, col) -> Image.Image:
    packed = np.concatenate([pos, nrm, col], axis=1).astype(np.float32)
    vbo = ctx.buffer(packed.tobytes())
    vao = ctx.vertex_array(
        program,
        [(vbo, "3f 3f 3f", "in_pos", "in_nrm", "in_col")],
    )
    span_x = max(float(pos[:, 0].max() - pos[:, 0].min()), 1e-4)
    span_y = max(float(pos[:, 1].max() - pos[:, 1].min()), 1e-4)
    pad = 0.88
    scale = min(2.0 * pad / span_x, 2.0 * pad / span_y)
    program["uCenter"].value = (
        float((pos[:, 0].min() + pos[:, 0].max()) * 0.5),
        float((pos[:, 1].min() + pos[:, 1].max()) * 0.5),
    )
    program["uScale"].value = scale
    ctx.clear(0.0, 0.0, 0.0, 0.0, depth=1.0)
    ctx.enable(moderngl.DEPTH_TEST)
    ctx.disable(moderngl.CULL_FACE)
    vao.render(moderngl.TRIANGLES)
    raw = fbo.read(components=4)
    image = Image.frombytes("RGBA", (WIDTH, HEIGHT), raw).transpose(Image.FLIP_TOP_BOTTOM)
    vao.release()
    vbo.release()
    return image


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--only", nargs="*", default=None)
    args = parser.parse_args()
    chosen = args.only or list(MODELS)
    OUT.mkdir(parents=True, exist_ok=True)
    ctx = moderngl.create_context(standalone=True)
    color = ctx.texture((WIDTH, HEIGHT), 4)
    depth = ctx.depth_renderbuffer((WIDTH, HEIGHT))
    fbo = ctx.framebuffer(color_attachments=[color], depth_attachment=depth)
    fbo.use()
    program = ctx.program(vertex_shader=VERTEX, fragment_shader=FRAGMENT)
    for species_id in chosen:
        relative, head_sign = MODELS[species_id]
        pos, nrm, col = load_oriented(ASSETS / relative, head_sign)
        image = cleanup(render(ctx, fbo, program, pos, nrm, col))
        destination = OUT / f"{species_id}.webp"
        image.save(destination, "WEBP", quality=82, method=6)
        print(f"{species_id} -> {destination.relative_to(ROOT)} ({destination.stat().st_size // 1024} KB)")


if __name__ == "__main__":
    main()
