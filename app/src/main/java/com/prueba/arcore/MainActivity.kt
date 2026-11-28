package com.prueba.arcore

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.ar.core.ArCoreApk
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import com.google.ar.core.Frame
import com.google.ar.core.ImageMetadata
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.EnumSet
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Minimal ARCore test app. Sirve para ver, ajuste a ajuste, si el seguimiento arranca y
 * cuanto aguanta en este movil. Cada segundo escribe una linea en logcat con la etiqueta "ARPrueba".
 */
class MainActivity : Activity(), GLSurfaceView.Renderer {

    private val ETIQUETA = "ARPrueba"

    private lateinit var glView: GLSurfaceView
    private lateinit var texto: TextView
    private lateinit var bFoco: Button
    private lateinit var bFps: Button
    private lateinit var bEis: Button
    private lateinit var bProf: Button

    // Ajustes que se cambian con los botones. Cada cambio reinicia la sesion y los contadores.
    private var focoAuto = true
    private var fps = 0          // 0 = el que elija ARCore por defecto
    private var eis = false
    private var profundidad = false

    @Volatile private var sesion: Session? = null
    private var instalacionPedida = false
    private var mensajeError: String? = null

    // Dibujo
    private val texId = IntArray(1)
    private var programa = 0
    private var aPos = 0
    private var aTex = 0
    private var texAsignada = false
    private var ancho = 0
    private var alto = 0
    private var geometriaCambiada = true
    private val quad: FloatBuffer = buf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val uv: FloatBuffer = buf(FloatArray(8))

    // Contadores (solo los toca el hilo de OpenGL)
    private var t0 = 0L
    private var primerSeg = -1.0
    private var segSeguido = 0.0
    private var ultimaT = 0L
    private var estabaSiguiendo = false
    private var perdidas = 0
    private var cuadros = 0
    private var cuadrosVentana = 0
    private var ultimoTs = 0L
    private var huecoMaxMs = 0.0
    private var ultimoInforme = 0L
    private var ultimoMotivo = ""
    private var planosMax = 0
    @Volatile private var infoSesion = ""
    private var infoLogueada = true
    // Metadatos de cada fotograma (de ARCore): exposicion, sensibilidad, skew del rolling shutter, duracion.
    private var expN = 0
    private var expSum = 0.0
    private var expMin = Double.MAX_VALUE
    private var expMax = 0.0
    private var isoUlt = -1
    private var skewUlt = -1.0
    private var durUlt = -1.0
    private var difSensorMs = 0.0   // frame.timestamp - SENSOR_TIMESTAMP, en ms

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = FrameLayout(this)
        glView = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(this@MainActivity)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setWillNotDraw(false)
        }
        raiz.addView(glView, FrameLayout.LayoutParams(-1, -1))

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(170, 0, 0, 0))
            setPadding(16, 16, 16, 8)
        }
        texto = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f; typeface = Typeface.MONOSPACE
            text = "Iniciando..."
        }
        panel.addView(texto)
        val fila = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun boton(alPulsar: () -> Unit) = Button(this).apply {
            textSize = 11f; isAllCaps = false
            setOnClickListener { alPulsar() }
            fila.addView(this, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        bFoco = boton { focoAuto = !focoAuto; reiniciar() }
        bFps = boton { fps = when (fps) { 0 -> 30; 30 -> 60; else -> 0 }; reiniciar() }
        bEis = boton { eis = !eis; reiniciar() }
        bProf = boton { profundidad = !profundidad; reiniciar() }
        boton { reiniciar() }.text = "Reiniciar"
        panel.addView(fila)
        raiz.addView(panel, FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        setContentView(raiz)
        pintarBotones()
        Log.i(ETIQUETA, "Movil: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, " +
            "ARCore SDK 1.57.0, build ${Build.DISPLAY}")
    }

    private fun pintarBotones() {
        bFoco.text = "Foco\n" + if (focoAuto) "AUTO" else "FIJO"
        bFps.text = "FPS\n" + if (fps == 0) "defecto" else fps.toString()
        bEis.text = "EIS\n" + if (eis) "si" else "no"
        bProf.text = "Prof.\n" + if (profundidad) "si" else "no"
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
            return
        }
        if (sesion == null) crearSesion()
        try { sesion?.resume() } catch (e: Exception) { error("resume: $e") }
        glView.onResume()
    }

    override fun onPause() {
        super.onPause()
        glView.onPause()
        try { sesion?.pause() } catch (_: Exception) {}
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        if (r.isNotEmpty() && r[0] == PackageManager.PERMISSION_GRANTED) onResume()
        else texto.text = "Sin permiso de camara: no se puede probar ARCore."
    }

    private fun error(m: String) { mensajeError = m; Log.e(ETIQUETA, m) }

    /** Cierra la sesion actual (en el hilo de OpenGL, para no cruzarse con update()) y abre otra con los ajustes nuevos. */
    private fun reiniciar() {
        pintarBotones()
        glView.queueEvent {
            try { sesion?.close() } catch (_: Exception) {}
            sesion = null
            runOnUiThread {
                crearSesion()
                try { sesion?.resume() } catch (e: Exception) { error("resume: $e") }
            }
        }
    }

    private fun crearSesion() {
        mensajeError = null
        try {
            when (ArCoreApk.getInstance().requestInstall(this, !instalacionPedida)) {
                ArCoreApk.InstallStatus.INSTALL_REQUESTED -> { instalacionPedida = true; return }
                else -> {}
            }
            val s = Session(this)
            var aviso = ""
            if (fps != 0) {
                val objetivo = if (fps == 30) CameraConfig.TargetFps.TARGET_FPS_30 else CameraConfig.TargetFps.TARGET_FPS_60
                val filtro = CameraConfigFilter(s).setTargetFps(EnumSet.of(objetivo))
                val lista = s.getSupportedCameraConfigs(filtro)
                if (lista.isNotEmpty()) s.cameraConfig = lista[0] else aviso = " (no hay config de $fps fps)"
            }
            val c = Config(s)
            c.focusMode = if (focoAuto) Config.FocusMode.AUTO else Config.FocusMode.FIXED
            c.updateMode = Config.UpdateMode.BLOCKING
            c.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
            c.lightEstimationMode = Config.LightEstimationMode.DISABLED
            c.instantPlacementMode = Config.InstantPlacementMode.DISABLED
            c.depthMode = if (profundidad && s.isDepthModeSupported(Config.DepthMode.AUTOMATIC))
                Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED
            c.imageStabilizationMode = if (eis && s.isImageStabilizationModeSupported(Config.ImageStabilizationMode.EIS))
                Config.ImageStabilizationMode.EIS else Config.ImageStabilizationMode.OFF
            s.configure(c)
            val cc = s.cameraConfig
            infoSesion = "SESION foco=${c.focusMode} fps=${cc.fpsRange} cpu=${cc.imageSize} tex=${cc.textureSize} " +
                "eis=${c.imageStabilizationMode} prof=${c.depthMode}$aviso"
            // Camara que usa ARCore y sus caracteristicas (una vez por sesion).
            try {
                val camId = cc.cameraId
                val ch = (getSystemService(CAMERA_SERVICE) as CameraManager).getCameraCharacteristics(camId)
                val fuente = ch.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)
                val calib = ch.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)?.joinToString(",") { "%.1f".format(it) }
                val fis = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                val pix = ch.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
                val dist = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString(",")
                infoSesion += " | CAMARA id=$camId fuenteTimestamp=${if (fuente == 1) "REALTIME" else "UNKNOWN($fuente)"} " +
                    "calibIntrinseca=[$calib] sensor=${fis?.width}x${fis?.height}mm pixeles=$pix focales(mm)=[$dist]"
            } catch (e: Exception) { infoSesion += " | CAMARA no se pudo leer: $e" }
            infoLogueada = false
            texAsignada = false
            geometriaCambiada = true
            t0 = 0L
            sesion = s
        } catch (e: Exception) {
            error("crearSesion: $e")
        }
    }

    // ---------------- OpenGL ----------------

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.1f, 0.1f, 0.1f, 1f)
        GLES20.glGenTextures(1, texId, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId[0])
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        val vs = compilar(GLES20.GL_VERTEX_SHADER,
            "attribute vec4 a_Position; attribute vec2 a_TexCoord; varying vec2 v_TexCoord;" +
            "void main(){ gl_Position = a_Position; v_TexCoord = a_TexCoord; }")
        val fs = compilar(GLES20.GL_FRAGMENT_SHADER,
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float; varying vec2 v_TexCoord; uniform samplerExternalOES sTexture;" +
            "void main(){ gl_FragColor = texture2D(sTexture, v_TexCoord); }")
        programa = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vs); GLES20.glAttachShader(it, fs); GLES20.glLinkProgram(it)
        }
        aPos = GLES20.glGetAttribLocation(programa, "a_Position")
        aTex = GLES20.glGetAttribLocation(programa, "a_TexCoord")
        texAsignada = false
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        GLES20.glViewport(0, 0, w, h)
        ancho = w; alto = h
        geometriaCambiada = true
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val s = sesion ?: run { mostrar(); return }
        try {
            if (!texAsignada) { s.setCameraTextureName(texId[0]); texAsignada = true; geometriaCambiada = true }
            if (geometriaCambiada && ancho > 0) { s.setDisplayGeometry(0, ancho, alto); geometriaCambiada = false }
            val frame = s.update()
            dibujarFondo(frame)
            contar(s, frame)
        } catch (e: Exception) {
            error("update: $e")
        }
        mostrar()
    }

    private fun dibujarFondo(frame: Frame) {
        if (frame.timestamp == 0L) return
        quad.rewind(); uv.rewind()
        frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quad,
            Coordinates2d.TEXTURE_NORMALIZED, uv)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(programa)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId[0])
        quad.rewind(); uv.rewind()
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, uv)
        GLES20.glEnableVertexAttribArray(aPos); GLES20.glEnableVertexAttribArray(aTex)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos); GLES20.glDisableVertexAttribArray(aTex)
        GLES20.glDepthMask(true)
    }

    private fun contar(s: Session, frame: Frame) {
        val ahora = System.nanoTime()
        if (t0 == 0L) { t0 = ahora; ultimaT = ahora; ultimoInforme = ahora; primerSeg = -1.0; segSeguido = 0.0
            perdidas = 0; cuadros = 0; cuadrosVentana = 0; huecoMaxMs = 0.0; ultimoTs = 0L; estabaSiguiendo = false; planosMax = 0 }
        val cam = frame.camera
        val sigue = cam.trackingState == TrackingState.TRACKING
        val dt = (ahora - ultimaT) / 1e9
        ultimaT = ahora
        if (sigue) {
            segSeguido += dt
            if (primerSeg < 0) { primerSeg = (ahora - t0) / 1e9; Log.i(ETIQUETA, "SEGUIMIENTO inicia a los %.1f s".format(primerSeg)) }
        }
        if (estabaSiguiendo && !sigue) { perdidas++; Log.i(ETIQUETA, "SEGUIMIENTO PERDIDO (${cam.trackingFailureReason}) a los %.1f s".format((ahora - t0) / 1e9)) }
        estabaSiguiendo = sigue
        ultimoMotivo = if (sigue) "-" else cam.trackingFailureReason.toString()
        if (frame.timestamp != 0L && frame.timestamp != ultimoTs) {
            try {
                val md = frame.imageMetadata
                val e = md.getLong(ImageMetadata.SENSOR_EXPOSURE_TIME) / 1e6
                expN++; expSum += e; if (e < expMin) expMin = e; if (e > expMax) expMax = e
                try { isoUlt = md.getInt(ImageMetadata.SENSOR_SENSITIVITY) } catch (_: Exception) {}
                try { skewUlt = md.getLong(ImageMetadata.SENSOR_ROLLING_SHUTTER_SKEW) / 1e6 } catch (_: Exception) {}
                try { durUlt = md.getLong(ImageMetadata.SENSOR_FRAME_DURATION) / 1e6 } catch (_: Exception) {}
                try { difSensorMs = (frame.timestamp - md.getLong(ImageMetadata.SENSOR_TIMESTAMP)) / 1e6 } catch (_: Exception) {}
            } catch (_: Exception) {}
            if (ultimoTs != 0L) { val gap = (frame.timestamp - ultimoTs) / 1e6; if (gap > huecoMaxMs) huecoMaxMs = gap }
            ultimoTs = frame.timestamp
            cuadros++; cuadrosVentana++
        }
        if (ahora - ultimoInforme >= 1_000_000_000L) {
            val seg = (ahora - t0) / 1e9
            val todos = s.getAllTrackables(Plane::class.java)
            val planos = todos.count { it.trackingState == TrackingState.TRACKING }
            if (todos.size > planosMax) planosMax = todos.size
            // Puntos de referencia que ve ARCore ahora (sin ellos no hay planos) y si un rayo al centro da con un plano.
            var puntos = -1
            try { val pc = frame.acquirePointCloud(); puntos = pc.points.remaining() / 4; pc.release() } catch (_: Exception) {}
            val aciertos = try { frame.hitTest(ancho / 2f, alto / 2f).count { it.trackable is Plane } } catch (_: Exception) { -1 }
            val fpsReal = cuadrosVentana * 1e9 / (ahora - ultimoInforme)
            val cc = s.cameraConfig
            val linea = "t=%.0fs estado=%s motivo=%s seguido=%.1fs(%.0f%%) perdidas=%d puntos=%d planos=%d/%d max=%d hitPlano=%d fps=%.1f huecoMax=%.0fms 1er=%s".format(
                seg, cam.trackingState, ultimoMotivo, segSeguido, if (seg > 0) 100 * segSeguido / seg else 0.0,
                perdidas, puntos, planos, todos.size, planosMax, aciertos, fpsReal, huecoMaxMs, if (primerSeg < 0) "nunca" else "%.1fs".format(primerSeg))
            val expMed = if (expN > 0) expSum / expN else -1.0
            val meta = "expo(ms)=%.1f/%.1f/%.1f iso=%d skew=%.2fms dur=%.1fms difTs=%.3fms".format(
                expMed, if (expN > 0) expMin else -1.0, expMax, isoUlt, skewUlt, durUlt, difSensorMs)
            expN = 0; expSum = 0.0; expMin = Double.MAX_VALUE; expMax = 0.0
            if (!infoLogueada && seg >= 3) { infoLogueada = true; Log.i(ETIQUETA, infoSesion) }
            Log.i(ETIQUETA, "$linea $meta")
            informeTexto = "Estado: ${cam.trackingState}  motivo: $ultimoMotivo\n" +
                "1er seguimiento: ${if (primerSeg < 0) "NUNCA (aun)" else "%.1f s".format(primerSeg)}\n" +
                "Seguido: %.1f de %.0f s (%.0f%%)   Perdidas: %d\n".format(segSeguido, seg, if (seg > 0) 100 * segSeguido / seg else 0.0, perdidas) +
                "Puntos: $puntos  Planos: $planos/${todos.size} (max $planosMax)  Rayo-plano: $aciertos\n" +
                "fps reales: %.1f   hueco max: %.0f ms\n".format(fpsReal, huecoMaxMs) +
                "Camara: ${cc.imageSize} fps ${cc.fpsRange}"
            cuadrosVentana = 0
            ultimoInforme = ahora
        }
    }

    @Volatile private var informeTexto = "Esperando fotogramas..."
    private var ultimoPintado = ""

    private fun mostrar() {
        val m = mensajeError
        val t = if (m != null) "ERROR: $m" else informeTexto
        if (t != ultimoPintado) { ultimoPintado = t; runOnUiThread { texto.text = t } }
    }

    private fun compilar(tipo: Int, codigo: String): Int = GLES20.glCreateShader(tipo).also {
        GLES20.glShaderSource(it, codigo); GLES20.glCompileShader(it)
    }

    private fun buf(a: FloatArray): FloatBuffer = ByteBuffer.allocateDirect(a.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); rewind() }
}
