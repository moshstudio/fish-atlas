package com.mosstudio.fishatlas.render

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import com.mosstudio.fishatlas.data.FishSpecies
import com.mosstudio.fishatlas.data.Profile
import com.mosstudio.fishatlas.data.Water
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tan

class FishGlView(context: Context) : GLSurfaceView(context) {
    private val renderer = FishRenderer(context.applicationContext)
    var onFocusChanged: ((Focus) -> Unit)? = null
    private var touching = false
    private var paused = false

    /** Idle swim / ambience at ~30fps once the camera has settled. */
    private val idlePulse = object : Runnable {
        override fun run() {
            if (paused || touching || renderMode == RENDERMODE_CONTINUOUSLY) return
            requestRender()
            postOnAnimationDelayed(this, IDLE_FRAME_MS)
        }
    }

    init {
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        renderer.onNeedsFrames = { post { wakeContinuous() } }
        renderer.onCameraSettled = { post { maybeRest() } }
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun show(species: FishSpecies) {
        renderer.show(species)
        wakeContinuous()
    }

    fun focus(mode: Focus) {
        renderer.focus(mode)
        wakeContinuous()
    }

    private fun wakeContinuous() {
        removeCallbacks(idlePulse)
        if (!paused) renderMode = RENDERMODE_CONTINUOUSLY
    }

    private fun maybeRest() {
        if (paused || touching || !renderer.isCameraSettled()) return
        if (renderMode == RENDERMODE_WHEN_DIRTY) return
        renderMode = RENDERMODE_WHEN_DIRTY
        removeCallbacks(idlePulse)
        postOnAnimation(idlePulse)
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                wakeContinuous()
                renderer.pinch(detector.scaleFactor)
                return true
            }
        },
    )

    private val gestures = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                renderer.focus(Focus.Whole)
                onFocusChanged?.invoke(Focus.Whole)
                wakeContinuous()
                return true
            }
        },
    )

    private var lastX = 0f
    private var lastY = 0f

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestures.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                wakeContinuous()
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount == 1 && !scaleDetector.isInProgress) {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    renderer.orbit(dx * 0.0085f, dy * 0.0085f)
                }
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                maybeRest()
            }
        }
        return true
    }

    override fun onResume() {
        paused = false
        super.onResume()
        wakeContinuous()
    }

    override fun onPause() {
        paused = true
        removeCallbacks(idlePulse)
        super.onPause()
    }

    companion object {
        private const val IDLE_FRAME_MS = 33L
    }
}

enum class Focus { Whole, Head, Scales, Tail }

private class FishRenderer(private val appContext: Context) : GLSurfaceView.Renderer {
    @Volatile var species: FishSpecies? = null
    @Volatile var yaw = DEFAULT_YAW
    @Volatile var pitch = DEFAULT_PITCH
    @Volatile var distance = DEFAULT_DISTANCE
    @Volatile var lookX = 0f
    @Volatile var lookY = compositionLookY(DEFAULT_DISTANCE)
    @Volatile private var goalYaw = yaw
    @Volatile private var goalPitch = pitch
    @Volatile private var goalDistance = distance
    @Volatile private var goalLookX = lookX
    @Volatile private var goalLookY = lookY
    var onNeedsFrames: (() -> Unit)? = null
    var onCameraSettled: (() -> Unit)? = null
    private var lastFrameNs = 0L
    private var settledNotified = false

    private var program = 0
    private var modelProgram = 0
    private var bgProgram = 0
    private var shadowProgram = 0
    private var albedoTex = 0
    private var specimen = false
    private var shadowY = -0.62f
    private var vbo = 0
    private var bodyIbo = 0
    private var finIbo = 0
    private var shadowVbo = 0
    private var bodyCount = 0
    private var finCount = 0
    private var vertexCount = 0
    private var builtId: String? = null
    private var builtTier: GraphicsTier? = null
    private var startNs = 0L
    private var width = 1
    private var height = 1

    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val mvp = FloatArray(16)

    fun show(species: FishSpecies) {
        val changed = this.species?.id != species.id
        this.species = species
        if (changed) {
            settledNotified = false
            applySpeciesCamera(species, snap = true)
            onNeedsFrames?.invoke()
        }
    }

    fun focus(mode: Focus) {
        settledNotified = false
        val fish = species
        when (mode) {
            Focus.Whole -> {
                if (fish != null) applySpeciesCamera(fish, snap = false)
                else aim(DEFAULT_YAW, DEFAULT_PITCH, DEFAULT_DISTANCE, 0f, compositionLookY(DEFAULT_DISTANCE))
            }
            Focus.Head -> {
                val headLookX = if (fish != null) {
                    fish.shape.length * (0.5f - 0.55f * fish.shape.headRatio)
                } else {
                    0.48f
                }
                aim(goalYaw, 0.08f, 1.15f, headLookX, 0.06f)
            }
            Focus.Scales -> aim(goalYaw, 0.55f, 0.98f, 0.02f, 0.08f)
            Focus.Tail -> aim(goalYaw, 0.12f, 1.35f, -0.52f, 0f)
        }
        onNeedsFrames?.invoke()
    }

    fun isCameraSettled(): Boolean {
        return abs(goalYaw - yaw) < SETTLE_EPS &&
            abs(goalPitch - pitch) < SETTLE_EPS &&
            abs(goalDistance - distance) < SETTLE_EPS &&
            abs(goalLookX - lookX) < SETTLE_EPS &&
            abs(goalLookY - lookY) < SETTLE_EPS
    }

    private fun applySpeciesCamera(fish: FishSpecies, snap: Boolean) {
        var nextYaw = DEFAULT_YAW
        var nextPitch = DEFAULT_PITCH
        var nextDistance = DEFAULT_DISTANCE
        when {
            fish.shape.flat -> {
                nextYaw = 0f
                nextPitch = 1.15f
            }
            fish.shape.profile == Profile.Eel || fish.shape.profile == Profile.Ribbon -> {
                nextDistance = 3.6f
            }
            fish.shape.profile == Profile.Deep || fish.shape.profile == Profile.Round -> {
                nextDistance = 2.9f
            }
        }
        val nextLookY = compositionLookY(nextDistance)
        if (snap) {
            yaw = nextYaw
            pitch = nextPitch
            distance = nextDistance
            lookX = 0f
            lookY = nextLookY
        }
        aim(nextYaw, nextPitch, nextDistance, 0f, nextLookY)
    }

    fun orbit(dYaw: Float, dPitch: Float) {
        settledNotified = false
        yaw += dYaw
        pitch = (pitch + dPitch).coerceIn(-1.15f, 1.2f)
        holdGesture()
        onNeedsFrames?.invoke()
    }

    fun pinch(scaleFactor: Float) {
        settledNotified = false
        distance = (distance / scaleFactor).coerceIn(0.72f, 8.5f)
        holdGesture()
        onNeedsFrames?.invoke()
    }

    private fun holdGesture() {
        goalYaw = yaw
        goalPitch = pitch
        goalDistance = distance
        goalLookX = lookX
        goalLookY = lookY
    }

    private fun aim(nextYaw: Float, nextPitch: Float, nextDistance: Float, nextLookX: Float, nextLookY: Float) {
        settledNotified = false
        goalYaw = nextYaw
        goalPitch = nextPitch
        goalDistance = nextDistance
        goalLookX = nextLookX
        goalLookY = nextLookY
    }

    private fun easeCamera() {
        val now = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0.016f else ((now - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
        lastFrameNs = now
        val blend = (1f - exp(-dt / 0.12f)).coerceIn(0f, 1f)
        yaw += (goalYaw - yaw) * blend
        pitch += (goalPitch - pitch) * blend
        distance += (goalDistance - distance) * blend
        lookX += (goalLookX - lookX) * blend
        lookY += (goalLookY - lookY) * blend
        if (!settledNotified && isCameraSettled()) {
            settledNotified = true
            onCameraSettled?.invoke()
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GraphicsQuality.init(appContext)
        val rendererName = GLES30.glGetString(GLES30.GL_RENDERER) ?: ""
        GraphicsQuality.refineWithRenderer(rendererName)
        program = linkProgram(VERTEX, FRAGMENT)
        modelProgram = linkProgram(MODEL_VERTEX, MODEL_FRAGMENT)
        bgProgram = linkProgram(BG_VERTEX, BG_FRAGMENT)
        shadowProgram = linkProgram(SHADOW_VERTEX, SHADOW_FRAGMENT)
        val buffers = IntArray(4)
        GLES30.glGenBuffers(4, buffers, 0)
        vbo = buffers[0]
        bodyIbo = buffers[1]
        finIbo = buffers[2]
        shadowVbo = buffers[3]
        uploadShadowQuad()
        albedoTex = 0
        builtId = null
        builtTier = null
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, this.width, this.height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val fish = species ?: return
        if (program == 0 || modelProgram == 0 || bgProgram == 0 || shadowProgram == 0) return
        val tier = GraphicsQuality.current()
        if (builtId != fish.id || builtTier != tier) {
            rebuildMesh(fish, tier)
        }
        if (startNs == 0L) startNs = System.nanoTime()
        val nowNs = System.nanoTime()
        val frameMs = if (lastFrameNs == 0L) 16f else ((nowNs - lastFrameNs) / 1_000_000f).coerceIn(0f, 100f)
        if (GraphicsQuality.onFrameMs(frameMs) && builtTier != GraphicsQuality.current()) {
            rebuildMesh(fish, GraphicsQuality.current())
        }
        val time = (nowNs - startNs) / 1_000_000_000f
        easeCamera()

        val palette = waterPalette(fish.water)
        GLES30.glClearColor(palette[0], palette[1], palette[2], 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val aspect = width.toFloat() / height.toFloat()
        Matrix.perspectiveM(projection, 0, 30f, aspect, 0.05f, 40f)
        // Idle micro-motion around eased pose (render thread only).
        val twoPi = (PI * 2.0).toFloat()
        val viewYaw = yaw + ((1.2 * PI / 180.0).toFloat()) * sin(time * 0.11f * twoPi)
        val viewPitch = pitch + ((0.6 * PI / 180.0).toFloat()) * sin(time * 0.07f * twoPi)
        val cosPitch = cos(viewPitch)
        val eyeX = lookX + distance * cosPitch * cos(viewYaw)
        val eyeY = lookY + distance * sin(viewPitch)
        val eyeZ = distance * cosPitch * sin(viewYaw)
        Matrix.setLookAtM(view, 0, eyeX, eyeY, eyeZ, lookX, lookY, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(mvp, 0, projection, 0, view, 0)

        // 1) Fullscreen underwater background (no depth write).
        drawBackground(palette, time)

        // 2) Contact shadow on y = -0.62 (blend, before fish).
        drawContactShadow(fish, palette)

        if (specimen) {
            drawSpecimen(time, eyeX, eyeY, eyeZ, palette)
            return
        }
        GLES30.glUseProgram(program)
        uniformMatrix("uMvp", mvp)
        GLES30.glUniform3f(loc("uCamPos"), eyeX, eyeY, eyeZ)
        GLES30.glUniform1f(loc("uTime"), time)
        GLES30.glUniform3f(loc("uFogColor"), palette[6], palette[7], palette[8])
        // nearCam: smoothstep(0.7, 2.0, distance) → mix to 25% amp when camera is close
        val nearT = ((distance - 0.7f) / 1.3f).coerceIn(0f, 1f)
        val nearCam = nearT * nearT * (3f - 2f * nearT)
        val swimAmp = 0.095f * (0.25f + 0.75f * nearCam)
        GLES30.glUniform1f(loc("uSwimAmp"), swimAmp)
        GLES30.glUniform1f(loc("uSwimFreq"), 1.6f)
        GLES30.glUniform1f(loc("uBodyScale"), 1.72f)
        GLES30.glUniform1f(loc("uFinFreq"), 5.5f)
        GLES30.glUniform3f(loc("uDorsal"), fish.dorsal.r, fish.dorsal.g, fish.dorsal.b)
        GLES30.glUniform3f(loc("uFlank"), fish.flank.r, fish.flank.g, fish.flank.b)
        GLES30.glUniform3f(loc("uBelly"), fish.belly.r, fish.belly.g, fish.belly.b)
        GLES30.glUniform3f(loc("uFin"), fish.fin.r, fish.fin.g, fish.fin.b)
        GLES30.glUniform3f(loc("uAccent"), fish.accent.r, fish.accent.g, fish.accent.b)
        GLES30.glUniform1i(loc("uPattern"), fish.pattern.ordinal)
        GLES30.glUniform1f(loc("uScaleCount"), fish.scaleCount)
        GLES30.glUniform1i(loc("uScaleStyle"), fish.scaleStyle)
        GLES30.glUniform1f(loc("uScaleSize"), fish.scaleSize)
        GLES30.glUniform1f(loc("uMetal"), fish.metal)
        GLES30.glUniform1f(loc("uFlat"), if (fish.shape.flat) 1f else 0f)
        GLES30.glUniform1f(loc("uHalfHeight"), fish.shape.height)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        val stride = 9 * 4
        enable(0, 3, stride, 0)
        enable(1, 3, stride, 12)
        enable(2, 2, stride, 24)
        enable(3, 1, stride, 32)

        // Body: opaque, no blending.
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, bodyIbo)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, bodyCount, GLES30.GL_UNSIGNED_INT, 0)

        // Fins only: alpha blend for membrane translucency.
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, finIbo)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, finCount, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun drawBackground(palette: FloatArray, time: Float) {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        for (i in 0..3) GLES30.glDisableVertexAttribArray(i)
        GLES30.glUseProgram(bgProgram)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(bgProgram, "uBottom"), palette[0], palette[1], palette[2])
        GLES30.glUniform3f(GLES30.glGetUniformLocation(bgProgram, "uMid"), palette[3], palette[4], palette[5])
        GLES30.glUniform3f(GLES30.glGetUniformLocation(bgProgram, "uTop"), palette[6], palette[7], palette[8])
        GLES30.glUniform1f(GLES30.glGetUniformLocation(bgProgram, "uTime"), time)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    private fun drawContactShadow(fish: FishSpecies, palette: FloatArray) {
        val len = fish.shape.length
        val halfMajor = 0.9f * len * 0.5f
        val halfMinor = 0.22f * len * 0.5f
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glUseProgram(shadowProgram)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(shadowProgram, "uMvp"), 1, false, mvp, 0)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(shadowProgram, "uCenter"), 0f, shadowY, 0f)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(shadowProgram, "uAxes"), halfMajor, halfMinor)
        // Shadow tint = mid background * 0.72
        GLES30.glUniform3f(
            GLES30.glGetUniformLocation(shadowProgram, "uShadowColor"),
            palette[3] * 0.72f,
            palette[4] * 0.72f,
            palette[5] * 0.72f,
        )
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, shadowVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 2 * 4, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(true)
    }

    private fun uploadShadowQuad() {
        // Unit square in XZ parameter space: x,z ∈ [-1,1] → scaled by uAxes in shader.
        val quad = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f,
        )
        val data = ByteBuffer.allocateDirect(quad.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        data.put(quad).position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, shadowVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.size * 4, data, GLES30.GL_STATIC_DRAW)
    }

    private fun rebuildMesh(fish: FishSpecies, tier: GraphicsTier) {
        val asset = SpecimenModels.assetFor(fish.id, tier)
        if (asset == null) {
            upload(buildFishMesh(fish))
            specimen = false
            shadowY = -0.62f
        } else {
            try {
                val mesh = GltfLoader.load(appContext, asset.path, fish.shape.length, asset.headSign)
                uploadSpecimen(mesh)
                specimen = true
                shadowY = mesh.shadowY
                mesh.albedo.recycle()
                Log.i("FishGlView", "Loaded ${asset.path} tier=$tier")
            } catch (error: Exception) {
                Log.e("FishGlView", "Specimen load failed for ${fish.id} tier=$tier", error)
                val lowerTiers = GraphicsQuality.lowerThan(tier)
                var recovered = false
                for (lower in lowerTiers) {
                    val fallback = SpecimenModels.assetFor(fish.id, lower) ?: continue
                    try {
                        val mesh = GltfLoader.load(appContext, fallback.path, fish.shape.length, fallback.headSign)
                        uploadSpecimen(mesh)
                        specimen = true
                        shadowY = mesh.shadowY
                        mesh.albedo.recycle()
                        recovered = true
                        break
                    } catch (nested: Exception) {
                        Log.e("FishGlView", "Fallback $lower failed for ${fish.id}", nested)
                    }
                }
                if (!recovered) {
                    upload(buildFishMesh(fish))
                    specimen = false
                    shadowY = -0.62f
                }
            }
        }
        builtId = fish.id
        builtTier = tier
    }

    private fun drawSpecimen(time: Float, eyeX: Float, eyeY: Float, eyeZ: Float, palette: FloatArray) {
        GLES30.glUseProgram(modelProgram)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(modelProgram, "uMvp"), 1, false, mvp, 0)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(modelProgram, "uCamPos"), eyeX, eyeY, eyeZ)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(modelProgram, "uFogColor"), palette[6], palette[7], palette[8])
        GLES30.glUniform1f(GLES30.glGetUniformLocation(modelProgram, "uTime"), time)
        val nearT = ((distance - 0.7f) / 1.3f).coerceIn(0f, 1f)
        val nearCam = nearT * nearT * (3f - 2f * nearT)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(modelProgram, "uSwimAmp"), 0.12f * (0.25f + 0.75f * nearCam))
        GLES30.glUniform1i(GLES30.glGetUniformLocation(modelProgram, "uAlbedo"), 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, albedoTex)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        val stride = 11 * 4
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, stride, 24)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 3, GLES30.GL_FLOAT, false, stride, 32)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(true)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, bodyIbo)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, bodyCount, GLES30.GL_UNSIGNED_INT, 0)
    }

    private fun uploadSpecimen(mesh: SpecimenMesh) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        val vertices = ByteBuffer.allocateDirect(mesh.vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        vertices.put(mesh.vertices).position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, mesh.vertices.size * 4, vertices, GLES30.GL_STATIC_DRAW)
        uploadIndices(bodyIbo, mesh.indices)
        bodyCount = mesh.indices.size
        finCount = 0
        if (albedoTex == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            albedoTex = ids[0]
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, albedoTex)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, mesh.albedo, 0)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
    }

    private fun upload(mesh: FishMesh) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        val vertices = ByteBuffer.allocateDirect(mesh.vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        vertices.put(mesh.vertices).position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, mesh.vertices.size * 4, vertices, GLES30.GL_STATIC_DRAW)
        uploadIndices(bodyIbo, mesh.bodyIndices)
        uploadIndices(finIbo, mesh.finIndices)
        bodyCount = mesh.bodyIndices.size
        finCount = mesh.finIndices.size
        vertexCount = mesh.vertices.size / 9
    }

    private fun uploadIndices(buffer: Int, indices: IntArray) {
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buffer)
        val data = ByteBuffer.allocateDirect(indices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asIntBuffer()
        data.put(indices).position(0)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.size * 4, data, GLES30.GL_STATIC_DRAW)
    }

    private fun enable(location: Int, size: Int, stride: Int, offset: Int) {
        GLES30.glEnableVertexAttribArray(location)
        GLES30.glVertexAttribPointer(location, size, GLES30.GL_FLOAT, false, stride, offset)
    }

    private fun loc(name: String) = GLES30.glGetUniformLocation(program, name)

    private fun uniformMatrix(name: String, value: FloatArray) {
        GLES30.glUniformMatrix4fv(loc(name), 1, false, value, 0)
    }
}

/** Place fish center at 46% screen height from bottom (NDC y = -0.08) with FOV 30°. */
private fun compositionLookY(distance: Float): Float {
    val halfFovRad = (15.0 * PI / 180.0).toFloat()
    return 0.08f * distance * tan(halfFovRad)
}

private val DEFAULT_YAW = (78.0 * PI / 180.0).toFloat()
private const val DEFAULT_PITCH = 0.16f
private const val DEFAULT_DISTANCE = 3.15f
private const val SETTLE_EPS = 0.0015f

/**
 * Per-water bottom / mid / top RGB (9 floats). Base gradient is
 * bottom (0.012, 0.045, 0.055) → top (0.06, 0.16, 0.19); Water shifts hue.
 */
private fun waterPalette(water: Water): FloatArray = when (water) {
    Water.Fresh -> floatArrayOf(
        0.014f, 0.052f, 0.048f,
        0.038f, 0.115f, 0.105f,
        0.070f, 0.175f, 0.160f,
    )
    Water.Salt -> floatArrayOf(
        0.010f, 0.038f, 0.062f,
        0.030f, 0.095f, 0.145f,
        0.050f, 0.145f, 0.205f,
    )
    Water.Brackish -> floatArrayOf(
        0.018f, 0.048f, 0.042f,
        0.042f, 0.100f, 0.082f,
        0.072f, 0.155f, 0.125f,
    )
    // Canonical base gradient; slight blue-green shift retained from prior Migratory clear color.
    Water.Migratory -> floatArrayOf(
        0.012f, 0.045f, 0.055f,
        0.034f, 0.100f, 0.120f,
        0.060f, 0.160f, 0.190f,
    )
}

private fun linkProgram(vertexSource: String, fragmentSource: String): Int {
    val vertex = compile(GLES30.GL_VERTEX_SHADER, vertexSource)
    val fragment = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
    val program = GLES30.glCreateProgram()
    GLES30.glAttachShader(program, vertex)
    GLES30.glAttachShader(program, fragment)
    GLES30.glLinkProgram(program)
    val status = IntArray(1)
    GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
    if (status[0] == 0) {
        val log = GLES30.glGetProgramInfoLog(program)
        GLES30.glDeleteProgram(program)
        throw IllegalStateException("Shader link failed: $log")
    }
    GLES30.glDeleteShader(vertex)
    GLES30.glDeleteShader(fragment)
    return program
}

private fun compile(type: Int, source: String): Int {
    val shader = GLES30.glCreateShader(type)
    // GLSL requires #version on the first line; trim raw-string leading/trailing newlines.
    GLES30.glShaderSource(shader, source.trim())
    GLES30.glCompileShader(shader)
    val status = IntArray(1)
    GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
    if (status[0] == 0) {
        val log = GLES30.glGetShaderInfoLog(shader)
        GLES30.glDeleteShader(shader)
        throw IllegalStateException("Shader compile failed: $log")
    }
    return shader
}

private const val MODEL_VERTEX = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
layout(location = 2) in vec2 aUv;
layout(location = 3) in vec3 aColor;

uniform mat4 uMvp;
uniform float uTime;
uniform float uSwimAmp;

out vec3 vNrm;
out vec2 vUv;
out vec3 vColor;
out vec3 vWorld;

void main() {
    vec3 p = aPos;
    float tail = clamp(-p.x, 0.0, 1.5);
    p.z += sin(uTime * 2.2 - p.x * 3.2) * uSwimAmp * tail * tail;
    vNrm = aNrm;
    vUv = vec2(aUv.x, 1.0 - aUv.y);
    vColor = aColor;
    vWorld = p;
    gl_Position = uMvp * vec4(p, 1.0);
}
"""

private const val MODEL_FRAGMENT = """#version 300 es
precision highp float;

in vec3 vNrm;
in vec2 vUv;
in vec3 vColor;
in vec3 vWorld;

uniform sampler2D uAlbedo;
uniform vec3 uCamPos;
uniform vec3 uFogColor;

out vec4 fragColor;

void main() {
    vec3 vc = max(vColor, vec3(0.02));
    vec3 albedo = pow(texture(uAlbedo, vUv).rgb * vc, vec3(2.2));
    vec3 n = normalize(vNrm);
    vec3 viewDir = normalize(uCamPos - vWorld);
    if (dot(n, viewDir) < 0.0) n = -n;
    vec3 l1 = normalize(vec3(0.30, 0.82, 0.48));
    vec3 l2 = normalize(vec3(-0.45, -0.30, 0.85));
    float ndl = clamp(dot(n, l1), 0.0, 1.0);
    float fill = clamp(dot(n, l2), 0.0, 1.0);
    float hemi = n.y * 0.5 + 0.5;
    vec3 color = albedo * (0.18 + 0.78 * ndl + 0.22 * fill);
    color += albedo * mix(vec3(0.08, 0.07, 0.05), vec3(0.18, 0.32, 0.36), hemi) * 0.45;
    vec3 halfVec = normalize(l1 + viewDir);
    color += pow(clamp(dot(n, halfVec), 0.0, 1.0), 36.0) * 0.10;
    float fog = 1.0 - exp(-length(uCamPos - vWorld) * 0.12);
    color = mix(color, uFogColor, fog * 0.28);
    fragColor = vec4(pow(color, vec3(1.0 / 2.2)), 1.0);
}
"""

private const val VERTEX = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
layout(location = 2) in vec2 aUv;
layout(location = 3) in float aPart;

uniform mat4 uMvp;
uniform float uTime;
uniform float uSwimAmp;
uniform float uSwimFreq;
uniform float uBodyScale;
uniform float uFinFreq;

out vec3 vNrm;
out vec2 vUv;
out vec3 vWorld;
out float vPart;
out float vUp;

void main() {
    vec3 p = aPos;
    float u = aUv.x;
    float spanT = aUv.y;
    float partId = floor(aPart);

    // Lateral traveling wave: amp grows toward tail, wavelength ~1.4 body lengths.
    float amp = uSwimAmp * (0.02 + 0.98 * pow(max(1.0 - u, 0.0), 1.8));
    float phase = uTime * uSwimFreq - u * 4.5;

    // Barbels: extra phase lag, 0.4x amplitude.
    if (partId > 4.5 && partId < 5.5) {
        amp *= 0.4;
        phase -= 0.3;
    }

    float dz = amp * sin(phase);
    float dzd = -amp * 4.5 * cos(phase);

    // Caudal (part 1, u < 0.12): inherit peduncle wave; tip lags 0.15 period, +18% amp.
    // Mesh spanT: 0 = fin root, 1 = trailing edge → tip scale = 1.0 + 0.18 * spanT.
    if (partId > 0.5 && partId < 1.5 && u < 0.12) {
        float amp0 = uSwimAmp;
        float phase0 = uTime * uSwimFreq;
        float lag = spanT * 0.15 * 6.28318530718;
        float tipScale = 1.0 + 0.18 * spanT;
        dz = amp0 * tipScale * sin(phase0 - lag);
        dzd = -amp0 * 4.5 * cos(phase0);
    }

    float squash = inversesqrt(1.0 + dzd * dzd);
    float zLocal = aPos.z * squash;
    p.z = zLocal + dz;
    p.x += 0.5 * dz * dzd * uBodyScale;

    // Dorsal / anal / other median fins (part 1, not caudal): ±2.5° sway about X, weighted by spanT.
    if (partId > 0.5 && partId < 1.5 && u >= 0.12) {
        float ang = sin(uTime * uSwimFreq + u * 2.0) * 0.043633 * spanT;
        float ca = cos(ang);
        float sa = sin(ang);
        float y1 = aPos.y * ca - zLocal * sa;
        float z1 = aPos.y * sa + zLocal * ca;
        p.y = y1;
        p.z = z1 + dz;
    }

    // Pectoral (1.5 < part < 2.5): paddle by rotating about X through section center (aPos.x, 0, 0).
    if (aPart > 1.5 && aPart < 2.5) {
        float angle = sin(uTime * uFinFreq + spanT * 1.2) * 0.35;
        float ca = cos(angle);
        float sa = sin(angle);
        float oy = aPos.y;
        float oz = zLocal;
        p.y = oy * ca - oz * sa;
        p.z = oy * sa + oz * ca + dz;
    }

    vUp = aPos.y;
    vNrm = aNrm;
    vUv = aUv;
    vPart = aPart;
    vWorld = p;
    gl_Position = uMvp * vec4(p, 1.0);
}
"""

private const val FRAGMENT = """#version 300 es
precision highp float;

in vec3 vNrm;
in vec2 vUv;
in vec3 vWorld;
in float vPart;
in float vUp;

uniform vec3 uCamPos;
uniform vec3 uDorsal;
uniform vec3 uFlank;
uniform vec3 uBelly;
uniform vec3 uFin;
uniform vec3 uAccent;
uniform int uPattern;
uniform float uScaleCount;
uniform int uScaleStyle;
uniform float uScaleSize;
uniform float uMetal;
uniform float uFlat;
uniform float uTime;
uniform float uHalfHeight;
uniform vec3 uFogColor;

out vec4 fragColor;

// SPDX-License-Identifier: MIT
// Overlapping-scale kernel adapted from E. T. Carter, "Burnish"
// (shader.gallery/scales). Lattice is rebuilt on the fish body UV.

float hash21(vec2 p) {
    p = fract(p * vec2(234.34, 435.345));
    p += dot(p, p + 34.23);
    return fract(p.x * p.y);
}

float valueNoise2D(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm4(vec2 p) {
    float v = 0.0;
    float a = 0.5;
    mat2 m = mat2(1.6, 1.2, -1.2, 1.6);
    for (int i = 0; i < 4; i++) {
        v += a * valueNoise2D(p);
        p = m * p;
        a *= 0.5;
    }
    return v;
}

void scaleAt(float i, float k, float qy, out vec2 c, out float rad, out float id) {
    float kk = mod(k, 28.0);
    float ox = 0.5 * mod(kk, 2.0);
    id = hash21(vec2(i, kk) + 0.37);
    float jx = hash21(vec2(i, kk) * 1.7 + 9.1) - 0.5;
    float jy = hash21(vec2(i, kk) * 2.3 + 4.7) - 0.5;
    float cy = (kk + 0.5) * 0.5 + jy * 0.03;
    cy += 14.0 * floor((qy - cy) / 14.0 + 0.5);
    c = vec2(i + ox + 0.5 + jx * 0.06, cy);
    rad = 0.64 * (1.0 + (id - 0.5) * 0.05);
}

vec3 perturbFromUvSlope(vec3 nBase, vec2 slope, bool stableUv) {
    vec3 dpdx = dFdx(vWorld);
    vec3 dpdy = dFdy(vWorld);
    float du = dFdx(vUv.x);
    float dv = dFdx(vUv.y);
    float eu = dFdy(vUv.x);
    float ev = dFdy(vUv.y);
    float det = du * ev - dv * eu;
    vec3 tangent = dpdx * ev - dpdy * dv;
    vec3 bitangent = dpdy * du - dpdx * eu;
    if (stableUv && abs(det) > 1e-6 && abs(det) < 0.25 && length(tangent) > 1e-5 && length(bitangent) > 1e-5) {
        float handed = det < 0.0 ? -1.0 : 1.0;
        vec3 tAxis = normalize(tangent) * handed;
        vec3 bAxis = normalize(bitangent) * handed;
        return normalize(tAxis * slope.x + bAxis * slope.y + nBase);
    }
    return nBase;
}

vec3 acesTonemap(vec3 x) {
    return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
}

void main() {
    bool isBody = vPart < 0.5;
    bool isFin = vPart > 0.5 && vPart < 2.5;
    bool isEye = vPart > 2.5 && vPart < 3.5;
    bool isPupil = vPart > 3.5 && vPart < 4.5;
    bool isBarbel = vPart > 4.5 && vPart < 5.5;

    float halfH = max(uHalfHeight, 0.02);
    float h = vUp / halfH;
    float backW = smoothstep(0.05, 0.55, h);
    float bellyW = 1.0 - smoothstep(-0.55, -0.05, h);

    vec3 base = mix(uFlank, uBelly, bellyW);
    base = mix(base, uDorsal, backW);
    base *= mix(1.0, 0.92, backW);
    vec3 throatWarm = vec3(1.06, 1.02, 0.94);
    base = mix(base, base * 1.04 * throatWarm, bellyW * 0.85);

    float alpha = 1.0;
    float specMul = 1.0;

    vec3 L1 = normalize(vec3(0.30, 0.82, 0.48));
    vec3 L1col = vec3(1.0, 0.96, 0.88);
    vec3 L2 = normalize(vec3(-0.45, -0.30, 0.85));
    vec3 L2col = vec3(0.42, 0.62, 0.78);

    if (isFin) {
        base = uFin;
        float finKind = floor(vPart);
        float rayR = fract(vPart);
        if (finKind >= 2.0) rayR = clamp(rayR / 0.499, 0.0, 1.0);
        float spanT = vUv.y;
        float groove = abs(fract(rayR * 16.0 + 0.5) - 0.5) * 2.0;
        float ridge = 1.0 - smoothstep(0.0, 0.12, groove);
        base *= mix(0.88, 1.12, ridge);
        base *= mix(1.0, 0.90, smoothstep(0.72, 1.0, spanT));
        alpha = mix(1.0, 0.55, smoothstep(0.15, 1.0, spanT));
        if (uPattern == 4) {
            float d1 = abs(vUv.x - 0.72);
            float d2 = abs(vUv.x - 0.48);
            float d3 = abs(vUv.x - 0.24);
            float band = min(d1, min(d2, d3));
            float white = 1.0 - smoothstep(0.04, 0.09, band);
            base = mix(base, uAccent, white * 0.85);
        }
    } else if (isEye) {
        base = vec3(0.93, 0.90, 0.82);
        specMul = 1.4;
    } else if (isPupil) {
        base = vec3(0.012);
        specMul = 0.3;
    } else if (isBarbel) {
        base = mix(uFlank, uBelly, 0.35);
    }

    if (isBody && uFlat > 0.5 && vUp < -0.004) {
        base = mix(vec3(0.90, 0.88, 0.82), uBelly, 0.2);
    }

    if (isBody && uFlat < 0.5) {
        float gill = 1.0 - smoothstep(0.0, 0.035, abs(vUv.x - 0.78));
        gill *= smoothstep(-0.08, 0.12, vUp);
        base *= 1.0 - gill * 0.38;
        float mouth = (1.0 - smoothstep(0.0, 0.012, abs(vUp + 0.01))) * smoothstep(0.86, 0.98, vUv.x);
        base *= 1.0 - mouth * 0.65;
    }

    vec3 normal = normalize(vNrm);
    if (!gl_FrontFacing) normal = -normal;
    vec3 scaleEdge = vec3(0.0);

    // Lateral line: flank midlines slightly toward dorsal (v≈0.12 / 0.38).
    float latDist = min(abs(vUv.y - 0.12), abs(vUv.y - 0.38));
    float latW = 0.015 * 0.5;
    float latMask = 1.0 - smoothstep(0.0, latW, latDist);
    float latBreak = 1.0 - smoothstep(0.0, latW * 0.15, latDist);

    if (isBody && uScaleStyle > 0) {
        vec3 skin = base;
        float cols = uScaleCount > 1.0 ? max(uScaleCount, 3.0) : max(1.0 / max(uScaleSize, 0.02), 3.0);
        const float rowPitch = 0.5;
        float period = 28.0 * rowPitch;
        vec2 q = vec2(vUv.x * cols, vUv.y * period);
        float qSpread = length(fwidth(q));
        float aa = clamp(qSpread * 0.55, 0.0015, 0.02);
        bool stableUv = qSpread < 0.08;
        float fadeFar = 1.0 - smoothstep(0.05, 0.10, qSpread);
        float j = floor(q.y / rowPitch);
        vec2 wc = q;
        float wr = 0.64;
        float wid = 0.5;
        float found = 0.0;
        float dfront = 10.0;
        float dwin = 10.0;
        for (int rowOff = 1; rowOff >= -1; rowOff--) {
            float k = j + float(rowOff);
            float wrapped = mod(k, 28.0);
            float ox = 0.5 * mod(wrapped, 2.0);
            float ic = floor(q.x - ox - 0.5);
            vec2 ca;
            vec2 cb;
            float ra;
            float rb;
            float ia;
            float ib;
            scaleAt(ic, k, q.y, ca, ra, ia);
            scaleAt(ic + 1.0, k, q.y, cb, rb, ib);
            // Aspect 1 : 1.15 elongated along body axis (u / q.x).
            float da = length((q - ca) * vec2(1.0 / 1.15, 1.0)) - ra;
            float db = length((q - cb) * vec2(1.0 / 1.15, 1.0)) - rb;
            if (uScaleStyle == 2) {
                float serrA = (hash21(ca * 3.1) - 0.5) * 0.08 * step(0.0, ca.x - q.x);
                float serrB = (hash21(cb * 3.1) - 0.5) * 0.08 * step(0.0, cb.x - q.x);
                da += serrA;
                db += serrB;
            } else if (uScaleStyle == 3) {
                vec2 da2 = abs((q - ca) * vec2(1.0 / 1.15, 1.0));
                vec2 db2 = abs((q - cb) * vec2(1.0 / 1.15, 1.0));
                da = max(da2.x, da2.y) - ra * 0.85;
                db = max(db2.x, db2.y) - rb * 0.85;
            }
            bool ina = da < aa;
            bool inb = db < aa;
            if (found < 0.5) {
                if (inb) {
                    wc = cb; wr = rb; wid = ib; dwin = db; found = 1.0;
                } else if (ina) {
                    wc = ca; wr = ra; wid = ia; dwin = da; found = 1.0;
                    dfront = min(dfront, db);
                } else {
                    dfront = min(dfront, min(da, db));
                }
            }
        }

        float bellyScale = mix(1.0, 0.35, smoothstep(0.55, 0.92, bellyW));
        float uMask = smoothstep(0.10, 0.14, vUv.x) * (1.0 - smoothstep(0.88, 0.92, vUv.x));
        float gillAvoid = 1.0 - smoothstep(0.0, 0.04, abs(vUv.x - 0.78)) * 0.85;
        float scaleZone = uMask * gillAvoid * bellyScale * (1.0 - latBreak) * fadeFar;

        if (found > 0.5 && scaleZone > 0.01) {
            vec2 delta = (q - wc) * vec2(1.0 / 1.15, 1.0);
            float reach = max(length(delta), 1e-4);
            vec2 nd = delta / wr;
            float rr = clamp(reach / wr, 0.0, 1.0);
            // Front edge thick / rear thin: tilt normal toward decreasing u (tail).
            float tilt = 0.22;
            float ring = sin(rr * rr * 46.0 + wid * 6.28318) * (1.0 - rr * 0.4);
            vec2 slope = nd * 0.38 + normalize(nd) * ring * 0.04;
            slope.x -= tilt;
            vec3 nScale = perturbFromUvSlope(normal, slope, stableUv);

            float shade = 0.95 + 0.05 * (wid * 2.0 - 1.0);
            base *= shade;
            float ao = 1.0 - 0.45 * exp(-max(dfront, 0.0) / 0.075);
            base *= clamp(ao, 0.45, 1.0);
            float cover = 1.0 - smoothstep(-aa, aa, dwin);
            base = mix(skin * 0.72, base, cover);
            float edge = 1.0 - smoothstep(0.0, 0.14 + aa * 2.0, -dwin);
            edge *= smoothstep(-aa, 0.0, -dwin);
            vec3 scaleView = normalize(uCamPos - vWorld);
            float ndvS = max(dot(nScale, scaleView), 0.0);
            scaleEdge = vec3(0.95, 0.92, 0.82) * edge * (0.25 + 0.35 * ndvS);
            base = mix(skin, base, scaleZone);
            normal = normalize(mix(normal, nScale, scaleZone * cover));
            scaleEdge *= scaleZone;
        } else {
            base = mix(skin, base, 0.0);
        }
    }

    if (isBody && latMask > 0.0) {
        normal = normalize(mix(normal, normal - vec3(0.0, 0.35, 0.0) * latMask, latMask));
        base *= mix(1.0, 0.94, latMask);
    }

    // Patterns (hash / fbm). Always attenuated by dorsal-belly so bands don't cut the belly.
    float patternGate = mix(1.0, 0.12, bellyW);
    if (isBody || (isFin && uPattern == 4)) {
        if (uPattern == 1) {
            float bandScale = 0.6 + 0.8 * hash21(vec2(floor(vUv.x * 14.0), 2.7));
            float nEdge = (valueNoise2D(vec2(vUv.x * 18.0, vUv.y * 6.0)) - 0.5) * 0.12;
            float band = 0.5 + 0.5 * sin((vUv.x + nEdge) * 22.0 * bandScale);
            float mark = smoothstep(0.58, 0.86, band) * 0.8 * patternGate;
            base = mix(base, uAccent, mark);
        } else if (uPattern == 2) {
            vec2 cell = vec2(vUv.x * 11.0, vUv.y * 7.0);
            vec2 id = floor(cell);
            float n = hash21(id);
            float rad = 0.14 * (0.7 + 0.6 * hash21(id + 4.2));
            float spot = 1.0 - smoothstep(rad * 0.55, rad, length(fract(cell) - 0.5));
            spot *= step(0.48, n);
            spot *= patternGate * smoothstep(-0.05, 0.18, h);
            base = mix(base, uAccent, spot);
        } else if (uPattern == 3) {
            float redN = fbm4(vUv * vec2(6.0, 4.0) + 1.3);
            float blkN = fbm4(vUv * vec2(4.5, 7.0) + 8.1);
            float red = smoothstep(0.42, 0.62, redN) * patternGate;
            float black = smoothstep(0.55, 0.72, blkN) * patternGate;
            base = mix(base, uAccent, red);
            base = mix(base, vec3(0.07, 0.06, 0.06), black * (1.0 - red));
        } else if (uPattern == 4) {
            float d1 = abs(vUv.x - 0.72);
            float d2 = abs(vUv.x - 0.48);
            float d3 = abs(vUv.x - 0.24);
            float band = min(d1, min(d2, d3));
            float nEdge = (valueNoise2D(vUv * 40.0) - 0.5) * 0.01;
            float white = 1.0 - smoothstep(0.028 + nEdge, 0.055 + nEdge, band);
            float black = (1.0 - smoothstep(0.05, 0.078, band)) * (1.0 - white);
            float gate = isFin ? 1.0 : patternGate;
            base = mix(base, vec3(0.05, 0.04, 0.04), black * gate);
            base = mix(base, uAccent, white * gate);
        } else if (uPattern == 5 || uPattern == 6) {
            float mott = fbm4(vUv * vec2(8.0, 5.0));
            float grade = mix(1.08, 0.86, backW);
            float mark = smoothstep(0.35, 0.68, mott) * patternGate;
            base = mix(base, uAccent, mark * (uPattern == 6 ? 0.45 : 0.78));
            base *= grade;
        }
    }

    // Eye iris ring + cornea on sclera.
    vec3 viewDir = normalize(uCamPos - vWorld);
    float NdotV = max(dot(normal, viewDir), 0.0);
    float F = 0.03 + 0.97 * pow(1.0 - NdotV, 5.0);
    if (isEye) {
        float irisMask = smoothstep(0.22, 0.42, NdotV) * (1.0 - smoothstep(0.70, 0.92, NdotV));
        vec3 irisCol = mix(uAccent, vec3(0.55, 0.38, 0.16), 0.35);
        base = mix(vec3(0.93, 0.90, 0.82), irisCol, irisMask);
    }

    // Dual lobe specular.
    float rough = mix(0.42, 0.14, uMetal);
    float rough4 = max(rough * rough * rough * rough, 1e-4);
    float expNarrow = 2.0 / rough4;
    float expWide = expNarrow * 0.08;
    vec3 R1 = reflect(-L1, normal);
    vec3 R2 = reflect(-L2, normal);
    float spec1 = pow(max(dot(R1, viewDir), 0.0), expNarrow) + 0.55 * pow(max(dot(R1, viewDir), 0.0), expWide);
    float spec2 = pow(max(dot(R2, viewDir), 0.0), expNarrow) + 0.55 * pow(max(dot(R2, viewDir), 0.0), expWide);
    float spec = (spec1 * 1.0 + spec2 * 0.35) * F * mix(0.22, 0.85, uMetal) * specMul;
    if (isBody) {
        spec += pow(1.0 - NdotV, 3.0) * 0.25 * (0.65 * max(dot(R1, viewDir), 0.0) + 0.35);
    }
    if (isPupil) {
        float glint = pow(max(dot(R1, viewDir), 0.0), 180.0);
        spec += glint * 1.8;
    }
    if (isEye) {
        spec += F * 0.35;
        base += vec3(0.08, 0.14, 0.22) * F * 0.35;
    }

    float diff1 = max(dot(normal, L1), 0.0);
    float diff2 = max(dot(normal, L2), 0.0);
    vec3 skyCol = vec3(0.16, 0.30, 0.34);
    vec3 groundCol = vec3(0.10, 0.09, 0.06);
    vec3 hemi = mix(groundCol, skyCol, normal.y * 0.5 + 0.5);
    vec3 R = reflect(-viewDir, normal);
    vec3 envRefl = mix(vec3(0.05, 0.10, 0.13), vec3(0.55, 0.72, 0.80), smoothstep(-0.6, 0.9, R.y));

    if (isFin) {
        float sss = pow(clamp(dot(-normal, L1), 0.0, 1.0), 1.6) * 0.8 + 0.2 * pow(1.0 - abs(normal.y), 2.0);
        base = mix(base, base * vec3(1.25, 0.85, 0.72), sss * 0.55);
    }

    vec3 color = base * (hemi + L1col * diff1 + L2col * diff2 * 0.35);
    color += L1col * spec;
    color += envRefl * F * mix(0.12, 0.45, uMetal);
    color += scaleEdge;

    color = acesTonemap(color);
    color = pow(max(color, 0.0), vec3(1.0 / 2.2));

    // Fog after tonemap so uFogColor matches the untone-mapped background top.
    float dist = length(uCamPos - vWorld);
    float fog = 1.0 - exp(-dist * 0.16);
    float cauA = fbm4(vec2(uTime * 0.03, uTime * 0.02));
    float cauB = fbm4(vec2(-uTime * 0.015, uTime * 0.025) + 17.0);
    float caustic = (cauA * 0.6 + cauB * 0.4 - 0.5) * 0.05;
    vec3 fogCol = uFogColor * (1.0 + caustic);
    color = mix(color, fogCol, fog * 0.55);

    fragColor = vec4(color, alpha);
}
"""

private const val BG_VERTEX = """#version 300 es
out vec2 vUv;
void main() {
    // Fullscreen triangle via gl_VertexID (no VBO).
    float x = float((gl_VertexID & 1) << 2) - 1.0;
    float y = float((gl_VertexID & 2) << 1) - 1.0;
    vUv = vec2(x, y) * 0.5 + 0.5;
    gl_Position = vec4(x, y, 0.999, 1.0);
}
"""

private const val BG_FRAGMENT = """#version 300 es
precision highp float;
in vec2 vUv;
uniform vec3 uBottom;
uniform vec3 uMid;
uniform vec3 uTop;
uniform float uTime;
out vec4 fragColor;

float hash21(vec2 p) {
    p = fract(p * vec2(234.34, 435.345));
    p += dot(p, p + 34.23);
    return fract(p.x * p.y);
}

float valueNoise2D(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm4(vec2 p) {
    float v = 0.0;
    float a = 0.5;
    mat2 m = mat2(1.6, 1.2, -1.2, 1.6);
    for (int i = 0; i < 4; i++) {
        v += a * valueNoise2D(p);
        p = m * p;
        a *= 0.5;
    }
    return v;
}

void main() {
    float t = vUv.y;
    vec3 low = mix(uBottom, uMid, smoothstep(0.0, 0.5, t));
    vec3 high = mix(uMid, uTop, smoothstep(0.5, 1.0, t));
    vec3 color = mix(low, high, step(0.5, t));

    // Two-layer low-frequency caustics; one layer drifts slowly; strength 0.05.
    float cauA = fbm4(vUv * 3.2 + vec2(uTime * 0.03, uTime * 0.02));
    float cauB = fbm4(vUv * 5.1 + vec2(-uTime * 0.015, uTime * 0.025) + 17.0);
    float caustic = (cauA * 0.6 + cauB * 0.4 - 0.5) * 0.05;
    color *= 1.0 + caustic;

    // Vignette: length(screenUv - 0.5)^4 * 0.18
    float vig = length(vUv - 0.5);
    color *= 1.0 - pow(vig, 4.0) * 0.18;

    fragColor = vec4(color, 1.0);
}
"""

private const val SHADOW_VERTEX = """#version 300 es
layout(location = 0) in vec2 aPos;
uniform mat4 uMvp;
uniform vec3 uCenter;
uniform vec2 uAxes;
out vec2 vLocal;
void main() {
    vLocal = aPos;
    vec3 p = uCenter + vec3(aPos.x * uAxes.x, 0.0, aPos.y * uAxes.y);
    gl_Position = uMvp * vec4(p, 1.0);
}
"""

private const val SHADOW_FRAGMENT = """#version 300 es
precision highp float;
in vec2 vLocal;
uniform vec3 uShadowColor;
out vec4 fragColor;
void main() {
    float e = length(vLocal);
    // Double smoothstep: solid core + soft falloff (内实外虚).
    float inner = 1.0 - smoothstep(0.0, 0.55, e);
    float outer = 1.0 - smoothstep(0.55, 1.0, e);
    float alpha = inner * 0.55 + outer * 0.35;
    fragColor = vec4(uShadowColor, alpha);
}
"""
