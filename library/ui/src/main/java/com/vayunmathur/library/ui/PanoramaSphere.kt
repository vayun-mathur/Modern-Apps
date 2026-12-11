package com.vayunmathur.library.ui

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin

/**
 * Interactive 360 viewer: projects an equirectangular image onto the inside of a
 * UV sphere (OpenGL ES 2.0). The user looks around by dragging and pinches to
 * zoom — no device motion. The initial view is centered on [crop]'s covered band,
 * so the imagery is in front on open.
 *
 * [loadTexture] is called on the GL thread when the surface is created, and is
 * passed `GL_MAX_TEXTURE_SIZE` so a caller decoding from disk can downsample to
 * something the device can actually upload. The bitmap is uploaded and then
 * released by this composable — it is never recycled here, so a caller may keep
 * holding it. Returning null leaves the sphere black.
 *
 * The surface is rebuilt whenever [textureKey] changes, which is what reloads the
 * texture and resets the look direction for a new panorama.
 *
 * [cameraState], if given, receives the live look direction so a caller can
 * project an overlay into the same scene. [initialYaw] overrides where the view
 * opens, in radians; the default centres the covered band. A caller stepping
 * between panoramas uses it to carry the viewer's facing across the move.
 */
@Composable
fun PanoramaSphere(
    crop: PanoramaCrop,
    textureKey: Any,
    modifier: Modifier = Modifier,
    cameraState: PanoramaCameraState? = null,
    initialYaw: Float? = null,
    loadTexture: (maxTextureSize: Int) -> Bitmap?,
) {
    val context = LocalContext.current
    val glView = remember(textureKey) {
        PanoramaSphereGLView(context, crop, initialYaw, cameraState, loadTexture)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(glView, lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> glView.onResume()
                    Lifecycle.Event.ON_PAUSE -> glView.onPause()
                    else -> {}
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            glView.onResume()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glView.onPause()
        }
    }

    AndroidView(modifier = modifier, factory = { glView })
}

internal class SphereRenderer(
    private val crop: PanoramaCrop,
    initialYaw: Float?,
    private val loadTexture: (Int) -> Bitmap?,
) : GLSurfaceView.Renderer {

    @Volatile var fov = PanoramaCameraState.DEFAULT_FOV_DEG

    // Look direction, radians. Initialized to the center of the covered band.
    @Volatile var yaw = 0f
        private set
    @Volatile var pitch = 0f
        private set

    fun addYaw(delta: Float) { yaw += delta }
    fun addPitch(delta: Float) { pitch = (pitch + delta).coerceIn(-MAX_PITCH, MAX_PITCH) }

    private lateinit var vertexBuffer: FloatBuffer
    private lateinit var texBuffer: FloatBuffer
    private lateinit var indexBuffer: ShortBuffer
    private var indexCount = 0

    private var program = 0
    private var textureId = 0
    private var aPos = 0
    private var aTex = 0
    private var uMvp = 0
    private var uTex = 0

    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val mvp = FloatArray(16)
    private var aspect = 1f

    init {
        val fullW = crop.fullWidth.toFloat().coerceAtLeast(1f)
        val fullH = crop.fullHeight.toFloat().coerceAtLeast(1f)
        val centerU = (crop.croppedLeft + crop.croppedWidth / 2f) / fullW
        val centerV = (crop.croppedTop + crop.croppedHeight / 2f) / fullH
        // Negated to match the mesh, where texture u sits at azimuth -u*2pi.
        yaw = initialYaw ?: (-centerU * 2.0 * Math.PI).toFloat()
        // Latitude of the band center; matches the mesh's phi = π/2 - v * π.
        pitch = ((Math.PI / 2.0 - centerV * Math.PI).toFloat()).coerceIn(-MAX_PITCH, MAX_PITCH)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE) // viewed from inside the sphere
        buildMesh()
        program = buildProgram()
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        aTex = GLES20.glGetAttribLocation(program, "aTex")
        uMvp = GLES20.glGetUniformLocation(program, "uMvp")
        uTex = GLES20.glGetUniformLocation(program, "uTex")
        textureId = uploadTexture()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        aspect = if (height == 0) 1f else width.toFloat() / height.toFloat()
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        Matrix.perspectiveM(projection, 0, fov, aspect, 0.1f, 10f)

        val cp = cos(pitch)
        val dirX = cp * sin(yaw)
        val dirY = sin(pitch)
        val dirZ = cp * cos(yaw)
        Matrix.setLookAtM(view, 0, 0f, 0f, 0f, dirX, dirY, dirZ, 0f, 1f, 0f)

        Matrix.multiplyMM(mvp, 0, projection, 0, view, 0)

        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glUniform1i(uTex, 0)

        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, vertexBuffer)
        GLES20.glEnableVertexAttribArray(aTex)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, texBuffer)

        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, indexBuffer)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aTex)
    }

    private fun buildMesh() {
        val positions = ArrayList<Float>()
        val texCoords = ArrayList<Float>()
        val indices = ArrayList<Short>()

        val fullW = crop.fullWidth.toFloat().coerceAtLeast(1f)
        val fullH = crop.fullHeight.toFloat().coerceAtLeast(1f)
        val cropW = crop.croppedWidth.toFloat().coerceAtLeast(1f)
        val cropH = crop.croppedHeight.toFloat().coerceAtLeast(1f)

        for (stack in 0..STACKS) {
            val vFull = stack.toFloat() / STACKS // 0 at top (+90 lat)
            val phi = Math.PI / 2.0 - vFull * Math.PI
            val cosPhi = cos(phi)
            val sinPhi = sin(phi)
            for (slice in 0..SLICES) {
                val uFull = slice.toFloat() / SLICES
                val theta = uFull * 2.0 * Math.PI
                // x is NEGATED so the texture runs the correct way round when the
                // sphere is viewed from the INSIDE. The camera's screen-right is
                // f x up, which decreases azimuth, so mapping u straight to +theta
                // renders the panorama horizontally mirrored (text reads backwards).
                // Placing u at -theta cancels that. Vertical is unaffected.
                val x = (-cosPhi * sin(theta)).toFloat()
                val y = sinPhi.toFloat()
                val z = (cosPhi * cos(theta)).toFloat()
                positions.add(x); positions.add(y); positions.add(z)

                // Map full-sphere UV into the stored (cropped) texture. Values
                // outside [0,1] fall outside the covered band → black in shader.
                val texU = (uFull * fullW - crop.croppedLeft) / cropW
                val texV = (vFull * fullH - crop.croppedTop) / cropH
                texCoords.add(texU); texCoords.add(texV)
            }
        }

        val cols = SLICES + 1
        for (stack in 0 until STACKS) {
            for (slice in 0 until SLICES) {
                val a = (stack * cols + slice).toShort()
                val b = (stack * cols + slice + 1).toShort()
                val c = ((stack + 1) * cols + slice).toShort()
                val d = ((stack + 1) * cols + slice + 1).toShort()
                indices.add(a); indices.add(c); indices.add(b)
                indices.add(b); indices.add(c); indices.add(d)
            }
        }

        vertexBuffer = positions.toFloatBuffer()
        texBuffer = texCoords.toFloatBuffer()
        indexBuffer = ByteBuffer.allocateDirect(indices.size * 2)
            .order(ByteOrder.nativeOrder()).asShortBuffer().apply {
                indices.forEach { put(it) }
                position(0)
            }
        indexCount = indices.size
    }

    private fun uploadTexture(): Int {
        val maxTex = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTex, 0)
        val bitmap = loadTexture(maxTex[0].coerceAtLeast(2048)) ?: return 0

        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val id = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        return id
    }

    private fun buildProgram(): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, vs)
        GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return p
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        return shader
    }

    private fun List<Float>.toFloatBuffer(): FloatBuffer =
        ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            forEach { put(it) }
            position(0)
        }

    companion object {
        private const val STACKS = 64
        private const val SLICES = 64
        // Just under ±90° to avoid a degenerate look-at (dir parallel to up).
        private const val MAX_PITCH = 1.5f

        private const val VERTEX_SHADER = """
            uniform mat4 uMvp;
            attribute vec4 aPos;
            attribute vec2 aTex;
            varying vec2 vTex;
            void main() {
                gl_Position = uMvp * aPos;
                vTex = aTex;
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uTex;
            varying vec2 vTex;
            void main() {
                if (vTex.x < 0.0 || vTex.x > 1.0 || vTex.y < 0.0 || vTex.y > 1.0) {
                    gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                } else {
                    gl_FragColor = texture2D(uTex, vTex);
                }
            }
        """
    }
}
