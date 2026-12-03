package com.mosstudio.fishatlas.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.opengl.Matrix
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

data class SpecimenMesh(
    /** Interleaved pos3 / nrm3 / uv2 / color3. */
    val vertices: FloatArray,
    val indices: IntArray,
    val albedo: Bitmap,
    val shadowY: Float,
)

object GltfLoader {
    fun load(context: Context, assetPath: String, targetLength: Float, headSign: Float = 1f): SpecimenMesh {
        val file = context.assets.open(assetPath).use { it.readBytes() }
        val (json, bin) = parseGlb(file)
        val textures = decodeImages(json, bin)
        val positions = ArrayList<Float>(4096)
        val normals = ArrayList<Float>(4096)
        val uvs = ArrayList<Float>(2048)
        val colors = ArrayList<Float>(4096)
        val indices = ArrayList<Int>(4096)
        val sceneIndex = json.optInt("scene", 0)
        val roots = json.getJSONArray("scenes").getJSONObject(sceneIndex).getJSONArray("nodes")
        val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        for (i in 0 until roots.length()) {
            collectNode(json, bin, roots.getInt(i), identity, positions, normals, uvs, colors, indices)
        }
        if (indices.isEmpty()) error("No triangles in $assetPath")
        orientAndFit(positions, normals, targetLength, headSign)
        val interleaved = FloatArray(positions.size / 3 * 11)
        var minY = Float.POSITIVE_INFINITY
        var vertex = 0
        var p = 0
        var n = 0
        var t = 0
        var c = 0
        while (p < positions.size) {
            val y = positions[p + 1]
            if (y < minY) minY = y
            interleaved[vertex] = positions[p]
            interleaved[vertex + 1] = y
            interleaved[vertex + 2] = positions[p + 2]
            interleaved[vertex + 3] = normals[n]
            interleaved[vertex + 4] = normals[n + 1]
            interleaved[vertex + 5] = normals[n + 2]
            interleaved[vertex + 6] = if (t < uvs.size) uvs[t] else 0f
            interleaved[vertex + 7] = if (t + 1 < uvs.size) uvs[t + 1] else 0f
            interleaved[vertex + 8] = if (c < colors.size) colors[c] else 1f
            interleaved[vertex + 9] = if (c + 1 < colors.size) colors[c + 1] else 1f
            interleaved[vertex + 10] = if (c + 2 < colors.size) colors[c + 2] else 1f
            vertex += 11
            p += 3
            n += 3
            t += 2
            c += 3
        }
        val albedo = baseColorBitmap(json, textures) ?: solidColor(Color.WHITE)
        return SpecimenMesh(interleaved, indices.toIntArray(), albedo, minY - 0.04f)
    }

    private fun parseGlb(file: ByteArray): Pair<JSONObject, ByteBuffer> {
        val header = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
        val magic = header.getInt(0)
        if (magic != 0x46546C67) error("Not a GLB file")
        var offset = 12
        var json: JSONObject? = null
        var bin: ByteBuffer? = null
        while (offset + 8 <= file.size) {
            val chunkLength = header.getInt(offset)
            val chunkType = header.getInt(offset + 4)
            val start = offset + 8
            if (chunkType == 0x4E4F534A) {
                val text = String(file, start, chunkLength, Charsets.UTF_8).trim { it <= ' ' || it == '\u0000' }
                json = JSONObject(text)
            } else if (chunkType == 0x004E4942) {
                // wrap() keeps index 0 at the start of the whole file. slice()
                // rebases index 0 onto this chunk so bufferView offsets line up.
                val view = ByteBuffer.wrap(file, start, chunkLength).order(ByteOrder.LITTLE_ENDIAN)
                bin = view.slice().order(ByteOrder.LITTLE_ENDIAN)
            }
            offset = start + chunkLength
        }
        return (json ?: error("GLB missing JSON")) to (bin ?: error("GLB missing binary"))
    }

    private fun decodeImages(json: JSONObject, bin: ByteBuffer): List<Bitmap?> {
        if (!json.has("images")) return emptyList()
        val images = json.getJSONArray("images")
        val views = json.getJSONArray("bufferViews")
        return List(images.length()) { index ->
            val image = images.getJSONObject(index)
            if (!image.has("bufferView")) return@List null
            val view = views.getJSONObject(image.getInt("bufferView"))
            val start = view.optInt("byteOffset", 0)
            val length = view.getInt("byteLength")
            val bytes = ByteArray(length)
            val slice = bin.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            slice.position(start)
            slice.get(bytes)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }
    }

    private fun solidColor(color: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawRect(0f, 0f, 8f, 8f, Paint().apply { this.color = color })
        return bitmap
    }

    private fun baseColorBitmap(json: JSONObject, images: List<Bitmap?>): Bitmap? {
        val materials = json.optJSONArray("materials") ?: return images.firstOrNull { it != null }
        val pbr = materials.getJSONObject(0).optJSONObject("pbrMetallicRoughness") ?: return images.firstOrNull { it != null }
        val tex = pbr.optJSONObject("baseColorTexture") ?: return images.firstOrNull { it != null }
        val textureIndex = tex.getInt("index")
        val source = json.getJSONArray("textures").getJSONObject(textureIndex).getInt("source")
        return images.getOrNull(source) ?: images.firstOrNull { it != null }
    }

    private fun collectNode(
        json: JSONObject,
        bin: ByteBuffer,
        nodeIndex: Int,
        parent: FloatArray,
        positions: ArrayList<Float>,
        normals: ArrayList<Float>,
        uvs: ArrayList<Float>,
        colors: ArrayList<Float>,
        indices: ArrayList<Int>,
    ) {
        val node = json.getJSONArray("nodes").getJSONObject(nodeIndex)
        val local = localMatrix(node)
        val world = FloatArray(16)
        Matrix.multiplyMM(world, 0, parent, 0, local, 0)
        if (node.has("mesh")) {
            val mesh = json.getJSONArray("meshes").getJSONObject(node.getInt("mesh"))
            val primitives = mesh.getJSONArray("primitives")
            for (p in 0 until primitives.length()) {
                val prim = primitives.getJSONObject(p)
                if (prim.optInt("mode", 4) != 4 || !prim.has("indices")) continue
                val attrs = prim.getJSONObject("attributes")
                if (!attrs.has("POSITION")) continue
                val base = positions.size / 3
                readVec3(json, bin, attrs.getInt("POSITION"), world, positions, isNormal = false)
                val added = positions.size / 3 - base
                if (attrs.has("NORMAL")) {
                    readVec3(json, bin, attrs.getInt("NORMAL"), world, normals, isNormal = true)
                } else {
                    repeat(added) {
                        normals.add(0f); normals.add(1f); normals.add(0f)
                    }
                }
                if (attrs.has("TEXCOORD_0")) {
                    readVec2(json, bin, attrs.getInt("TEXCOORD_0"), uvs)
                } else {
                    repeat(added) { uvs.add(0f); uvs.add(0f) }
                }
                if (attrs.has("COLOR_0")) {
                    readColor(json, bin, attrs.getInt("COLOR_0"), colors)
                } else {
                    repeat(added) {
                        colors.add(1f); colors.add(1f); colors.add(1f)
                    }
                }
                readIndices(json, bin, prim.getInt("indices"), base, indices)
            }
        }
        val children = node.optJSONArray("children") ?: return
        for (c in 0 until children.length()) {
            collectNode(json, bin, children.getInt(c), world, positions, normals, uvs, colors, indices)
        }
    }

    private fun localMatrix(node: JSONObject): FloatArray {
        val m = FloatArray(16)
        if (node.has("matrix")) {
            val arr = node.getJSONArray("matrix")
            for (i in 0 until 16) m[i] = arr.getDouble(i).toFloat()
            return m
        }
        Matrix.setIdentityM(m, 0)
        val t = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        val r = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        val s = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        if (node.has("translation")) {
            val tr = node.getJSONArray("translation")
            Matrix.translateM(t, 0, tr.getDouble(0).toFloat(), tr.getDouble(1).toFloat(), tr.getDouble(2).toFloat())
        }
        if (node.has("rotation")) {
            val q = node.getJSONArray("rotation")
            quaternionToMatrix(q.getDouble(0).toFloat(), q.getDouble(1).toFloat(), q.getDouble(2).toFloat(), q.getDouble(3).toFloat(), r)
        }
        if (node.has("scale")) {
            val sc = node.getJSONArray("scale")
            Matrix.scaleM(s, 0, sc.getDouble(0).toFloat(), sc.getDouble(1).toFloat(), sc.getDouble(2).toFloat())
        }
        val rs = FloatArray(16)
        Matrix.multiplyMM(rs, 0, r, 0, s, 0)
        Matrix.multiplyMM(m, 0, t, 0, rs, 0)
        return m
    }

    private fun quaternionToMatrix(x: Float, y: Float, z: Float, w: Float, out: FloatArray) {
        val xx = x * x
        val yy = y * y
        val zz = z * z
        val xy = x * y
        val xz = x * z
        val yz = y * z
        val wx = w * x
        val wy = w * y
        val wz = w * z
        out[0] = 1f - 2f * (yy + zz)
        out[4] = 2f * (xy - wz)
        out[8] = 2f * (xz + wy)
        out[12] = 0f
        out[1] = 2f * (xy + wz)
        out[5] = 1f - 2f * (xx + zz)
        out[9] = 2f * (yz - wx)
        out[13] = 0f
        out[2] = 2f * (xz - wy)
        out[6] = 2f * (yz + wx)
        out[10] = 1f - 2f * (xx + yy)
        out[14] = 0f
        out[3] = 0f
        out[7] = 0f
        out[11] = 0f
        out[15] = 1f
    }

    private fun readVec3(
        json: JSONObject,
        bin: ByteBuffer,
        accessorIndex: Int,
        transform: FloatArray,
        out: ArrayList<Float>,
        isNormal: Boolean,
    ) {
        val accessor = json.getJSONArray("accessors").getJSONObject(accessorIndex)
        val view = json.getJSONArray("bufferViews").getJSONObject(accessor.getInt("bufferView"))
        val start = view.optInt("byteOffset", 0) + accessor.optInt("byteOffset", 0)
        val count = accessor.getInt("count")
        val stride = if (view.has("byteStride")) view.getInt("byteStride") else 12
        val src = bin.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val normalMat = FloatArray(16)
        if (isNormal) invertTranspose3(transform, normalMat)
        val point = FloatArray(4)
        val result = FloatArray(4)
        for (i in 0 until count) {
            val at = start + i * stride
            src.position(at)
            val x = src.float
            val y = src.float
            val z = src.float
            if (isNormal) {
                point[0] = x; point[1] = y; point[2] = z; point[3] = 0f
                Matrix.multiplyMV(result, 0, normalMat, 0, point, 0)
                var nx = result[0]
                var ny = result[1]
                var nz = result[2]
                val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-8f)
                nx /= len; ny /= len; nz /= len
                out.add(nx); out.add(ny); out.add(nz)
            } else {
                point[0] = x; point[1] = y; point[2] = z; point[3] = 1f
                Matrix.multiplyMV(result, 0, transform, 0, point, 0)
                out.add(result[0]); out.add(result[1]); out.add(result[2])
            }
        }
    }

    private fun readVec2(json: JSONObject, bin: ByteBuffer, accessorIndex: Int, out: ArrayList<Float>) {
        val accessor = json.getJSONArray("accessors").getJSONObject(accessorIndex)
        val view = json.getJSONArray("bufferViews").getJSONObject(accessor.getInt("bufferView"))
        val start = view.optInt("byteOffset", 0) + accessor.optInt("byteOffset", 0)
        val count = accessor.getInt("count")
        val stride = if (view.has("byteStride")) view.getInt("byteStride") else 8
        val src = bin.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) {
            src.position(start + i * stride)
            out.add(src.float)
            out.add(src.float)
        }
    }

    private fun readColor(json: JSONObject, bin: ByteBuffer, accessorIndex: Int, out: ArrayList<Float>) {
        val accessor = json.getJSONArray("accessors").getJSONObject(accessorIndex)
        val view = json.getJSONArray("bufferViews").getJSONObject(accessor.getInt("bufferView"))
        val start = view.optInt("byteOffset", 0) + accessor.optInt("byteOffset", 0)
        val count = accessor.getInt("count")
        val component = accessor.getInt("componentType")
        val type = accessor.getString("type")
        val channels = if (type == "VEC4") 4 else 3
        val normalized = accessor.optBoolean("normalized", component == 5121 || component == 5123)
        val elementBytes = when (component) {
            5121 -> 1
            5123 -> 2
            else -> 4
        }
        val stride = if (view.has("byteStride")) view.getInt("byteStride") else elementBytes * channels
        val src = bin.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) {
            val at = start + i * stride
            val rgb = FloatArray(3)
            for (c in 0 until 3) {
                val value = when (component) {
                    5121 -> {
                        val raw = src.get(at + c).toInt() and 0xff
                        if (normalized) raw / 255f else raw.toFloat()
                    }
                    5123 -> {
                        val raw = src.getShort(at + c * 2).toInt() and 0xffff
                        if (normalized) raw / 65535f else raw.toFloat()
                    }
                    else -> src.getFloat(at + c * 4)
                }
                rgb[c] = value
            }
            out.add(rgb[0]); out.add(rgb[1]); out.add(rgb[2])
        }
    }

    private fun readIndices(json: JSONObject, bin: ByteBuffer, accessorIndex: Int, base: Int, out: ArrayList<Int>) {
        val accessor = json.getJSONArray("accessors").getJSONObject(accessorIndex)
        val view = json.getJSONArray("bufferViews").getJSONObject(accessor.getInt("bufferView"))
        val start = view.optInt("byteOffset", 0) + accessor.optInt("byteOffset", 0)
        val count = accessor.getInt("count")
        val component = accessor.getInt("componentType")
        val stride = if (view.has("byteStride")) view.getInt("byteStride") else when (component) {
            5121 -> 1
            5123 -> 2
            else -> 4
        }
        val src = bin.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) {
            val at = start + i * stride
            val index = when (component) {
                5121 -> src.get(at).toInt() and 0xff
                5123 -> src.getShort(at).toInt() and 0xffff
                5125 -> src.getInt(at)
                else -> error("Unsupported index component $component")
            }
            out.add(base + index)
        }
    }

    /** Model space is Y-up with length along Z. App space is Y-up with the head toward +X. */
    private fun orientAndFit(positions: ArrayList<Float>, normals: ArrayList<Float>, targetLength: Float, headSign: Float) {
        var i = 0
        while (i < positions.size) {
            val x = positions[i]
            val y = positions[i + 1]
            val z = positions[i + 2]
            positions[i] = z * headSign
            positions[i + 1] = y
            positions[i + 2] = -x * headSign
            i += 3
        }
        i = 0
        while (i < normals.size) {
            val x = normals[i]
            val y = normals[i + 1]
            val z = normals[i + 2]
            normals[i] = z * headSign
            normals[i + 1] = y
            normals[i + 2] = -x * headSign
            i += 3
        }
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        i = 0
        while (i < positions.size) {
            val x = positions[i]
            val y = positions[i + 1]
            val z = positions[i + 2]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            if (z < minZ) minZ = z
            if (z > maxZ) maxZ = z
            i += 3
        }
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        // Prefer the post-orient X span (head–tail). Fall back to the longest
        // axis so mis-oriented scans still fit the camera frustum.
        val spanX = (maxX - minX).coerceAtLeast(1e-4f)
        val spanY = (maxY - minY).coerceAtLeast(1e-4f)
        val spanZ = (maxZ - minZ).coerceAtLeast(1e-4f)
        val span = maxOf(spanX, spanY, spanZ)
        val scale = targetLength / span
        i = 0
        while (i < positions.size) {
            positions[i] = (positions[i] - cx) * scale
            positions[i + 1] = (positions[i + 1] - cy) * scale
            positions[i + 2] = (positions[i + 2] - cz) * scale
            i += 3
        }
    }

    private fun invertTranspose3(m: FloatArray, out: FloatArray) {
        val a = m[0]; val b = m[4]; val c = m[8]
        val d = m[1]; val e = m[5]; val f = m[9]
        val g = m[2]; val h = m[6]; val i = m[10]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        val inv = if (kotlin.math.abs(det) < 1e-8f) 1f else 1f / det
        Matrix.setIdentityM(out, 0)
        out[0] = (e * i - f * h) * inv
        out[1] = (c * h - b * i) * inv
        out[2] = (b * f - c * e) * inv
        out[4] = (f * g - d * i) * inv
        out[5] = (a * i - c * g) * inv
        out[6] = (c * d - a * f) * inv
        out[8] = (d * h - e * g) * inv
        out[9] = (b * g - a * h) * inv
        out[10] = (a * e - b * d) * inv
        val i00 = out[0]; val i10 = out[1]; val i20 = out[2]
        val i01 = out[4]; val i11 = out[5]; val i21 = out[6]
        val i02 = out[8]; val i12 = out[9]; val i22 = out[10]
        out[0] = i00; out[1] = i01; out[2] = i02
        out[4] = i10; out[5] = i11; out[6] = i12
        out[8] = i20; out[9] = i21; out[10] = i22
    }
}
