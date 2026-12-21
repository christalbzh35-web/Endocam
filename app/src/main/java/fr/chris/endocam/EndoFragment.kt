package fr.chris.endocam

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.jiangdg.ausbc.MultiCameraClient
import com.jiangdg.ausbc.base.CameraFragment
import com.jiangdg.ausbc.callback.ICameraStateCallBack
import com.jiangdg.ausbc.callback.ICaptureCallBack
import com.jiangdg.ausbc.camera.bean.CameraRequest
import com.jiangdg.ausbc.widget.AspectRatioTextureView
import com.jiangdg.ausbc.widget.IAspectRatio
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class EndoFragment : CameraFragment() {

    private lateinit var cameraView: AspectRatioTextureView
    private lateinit var cameraBox: ViewGroup
    private lateinit var overlay: View
    private lateinit var ovIcon: TextView
    private lateinit var ovTitle: TextView
    private lateinit var ovText: TextView
    private lateinit var ovButton: Button
    private lateinit var chip: TextView
    private lateinit var controls: View
    private lateinit var btnVideo: TextView

    private var phase = 0            // 0 attente, 1 ouverte, 2 fermée, 3 erreur
    private var errorMsg = ""
    private var sizesText = ""
    private var waitedTooLong = false
    private var recording = false
    private var uiHidden = false
    private var overlayAction: (() -> Unit)? = null

    private val modeNames = listOf("OpenGL + YUYV", "Normal + YUYV", "OpenGL + MJPEG", "Normal + MJPEG")

    // ---------- réglages mémorisés ----------
    private fun prefs() = requireContext().getSharedPreferences("endo", Context.MODE_PRIVATE)
    private fun modeIndex() = prefs().getInt("mode2", 0).coerceIn(0, 3)
    private fun reqW() = prefs().getInt("w", 640)
    private fun reqH() = prefs().getInt("h", 480)

    private var prefContrast: Int
        get() = prefs().getInt("prefContrast", 50)
        set(v) { prefs().edit().putInt("prefContrast", v).apply() }
    private var prefBright: Int
        get() = prefs().getInt("prefBright", 50)
        set(v) { prefs().edit().putInt("prefBright", v).apply() }
    private var prefSat: Int
        get() = prefs().getInt("prefSat", 50)
        set(v) { prefs().edit().putInt("prefSat", v).apply() }
    private var prefFill: Boolean
        get() = prefs().getBoolean("fill", true)
        set(v) { prefs().edit().putBoolean("fill", v).apply() }
    private var prefRotation: Int
        get() = prefs().getInt("rot", 0)
        set(v) { prefs().edit().putInt("rot", v).apply() }
    private var prefMirror: Boolean
        get() = prefs().getBoolean("mirror", false)
        set(v) { prefs().edit().putBoolean("mirror", v).apply() }

    // ---------- vue ----------
    override fun getRootView(inflater: LayoutInflater, container: ViewGroup?): View {
        val v = inflater.inflate(R.layout.fragment_endo, container, false)
        cameraView = v.findViewById(R.id.cameraView)
        cameraBox = v.findViewById(R.id.cameraContainer)
        overlay = v.findViewById(R.id.overlay)
        ovIcon = v.findViewById(R.id.ovIcon)
        ovTitle = v.findViewById(R.id.ovTitle)
        ovText = v.findViewById(R.id.ovText)
        ovButton = v.findViewById(R.id.ovButton)
        chip = v.findViewById(R.id.chip)
        controls = v.findViewById(R.id.controls)
        btnVideo = v.findViewById(R.id.btnVideo)

        v.findViewById<View>(R.id.btnPhoto).setOnClickListener { takePhoto() }
        btnVideo.setOnClickListener { toggleVideo() }
        v.findViewById<View>(R.id.btnSettings).setOnClickListener { showSettings() }
        ovButton.setOnClickListener { overlayAction?.invoke() }

        // Un appui sur l'image masque / affiche les boutons.
        v.setOnClickListener {
            uiHidden = !uiHidden
            val vis = if (uiHidden) View.GONE else View.VISIBLE
            controls.visibility = vis
            chip.visibility = vis
        }

        cameraView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyFit() }
        cameraBox.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyFit() }
        applyFilter()
        applyFit()
        updateUi()
        v.postDelayed({
            if (phase == 0) { waitedTooLong = true; updateUi() }
        }, 8000)
        return v
    }

    override fun onResume() {
        super.onResume()
        updateUi()
    }

    override fun getCameraView(): IAspectRatio = cameraView
    override fun getCameraViewContainer(): ViewGroup = cameraBox

    // Taille et mode demandés au démarrage (méthode la plus fiable avec cette bibliothèque).
    override fun getCameraRequest(): CameraRequest {
        val m = modeIndex()
        val render = if (m == 1 || m == 3) CameraRequest.RenderMode.NORMAL else CameraRequest.RenderMode.OPENGL
        val format = if (m <= 1) CameraRequest.PreviewFormat.FORMAT_YUYV else CameraRequest.PreviewFormat.FORMAT_MJPEG
        return CameraRequest.Builder()
            .setPreviewWidth(reqW())
            .setPreviewHeight(reqH())
            .setRenderMode(render)
            .setPreviewFormat(format)
            .setAspectRatioShow(true)
            .setRawPreviewData(false)
            .create()
    }

    override fun onCameraState(
        self: MultiCameraClient.ICamera,
        code: ICameraStateCallBack.State,
        msg: String?
    ) {
        when (code) {
            ICameraStateCallBack.State.OPENED -> {
                phase = 1
                sizesText = getAllPreviewSizes()?.joinToString { "${it.width}×${it.height}" } ?: "inconnues"
            }
            ICameraStateCallBack.State.CLOSED -> phase = 2
            ICameraStateCallBack.State.ERROR -> { phase = 3; errorMsg = msg ?: "" }
            else -> {}
        }
        activity?.runOnUiThread { updateUi() }
    }

    // ---------- état à l'écran ----------
    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(requireContext(), p) == PackageManager.PERMISSION_GRANTED

    private fun showOverlay(icon: String, title: String, text: String, btn: String?, action: (() -> Unit)?) {
        overlay.visibility = View.VISIBLE
        ovIcon.text = icon
        ovTitle.text = title
        ovText.text = text
        overlayAction = action
        if (btn == null) {
            ovButton.visibility = View.GONE
        } else {
            ovButton.visibility = View.VISIBLE
            ovButton.text = btn
        }
    }

    private fun updateUi() {
        if (!::overlay.isInitialized || !isAdded) return
        val camOk = granted(Manifest.permission.CAMERA)
        val retry = { restartApp(requireActivity()) }
        when {
            !camOk -> {
                chip.text = "⚪ Autorisation manquante"
                showOverlay(
                    "🔒", "Autorisation nécessaire",
                    "Android exige l'autorisation « Caméra » pour toute caméra USB.\nOuvrez les réglages, puis Autorisations > Caméra > Autoriser.",
                    "Ouvrir les réglages"
                ) {
                    startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${requireContext().packageName}"))
                    )
                }
            }
            phase == 1 -> {
                overlay.visibility = View.GONE
                chip.text = if (recording) "🔴 Enregistrement…" else "🟢 Connecté · ${currentSizeText()}"
            }
            phase == 2 -> {
                chip.text = "⚪ Déconnecté"
                showOverlay("🔌", "Endoscope déconnecté", "Rebranchez-le, ou touchez Réessayer.", "Réessayer", retry)
            }
            phase == 3 -> {
                chip.text = "🟠 Problème de connexion"
                showOverlay("⚠️", "Problème de connexion",
                    errorMsg.ifEmpty { "Erreur inconnue." }, "Réessayer", retry)
            }
            else -> {
                chip.text = "⚪ En attente de l'endoscope"
                showOverlay(
                    "🔌", "Branchez votre endoscope",
                    "Sur la prise USB du téléphone (avec un adaptateur OTG si besoin).\nL'image démarre toute seule.",
                    if (waitedTooLong) "Toujours rien ? Réessayer" else null, retry
                )
            }
        }
    }

    private fun currentSizeText(): String {
        val sz = getCurrentPreviewSize()
        return if (sz != null) "${sz.width}×${sz.height}" else "${reqW()}×${reqH()}"
    }

    // ---------- affichage plein écran, rotation, miroir ----------
    private fun applyFit() {
        if (!::cameraView.isInitialized || !isAdded) return
        val vw = cameraView.width.toFloat()
        val vh = cameraView.height.toFloat()
        val bw = cameraBox.width.toFloat()
        val bh = cameraBox.height.toFloat()
        if (vw <= 0f || vh <= 0f || bw <= 0f || bh <= 0f) return
        val quarter = (prefRotation / 90) % 2 == 1
        val ew = if (quarter) vh else vw
        val eh = if (quarter) vw else vh
        val s = if (prefFill) max(bw / ew, bh / eh) else min(bw / ew, bh / eh)
        cameraView.rotation = prefRotation.toFloat()
        cameraView.scaleX = if (prefMirror) -s else s
        cameraView.scaleY = s
    }

    // ---------- confort d'image (aperçu uniquement) ----------
    private fun applyFilter() {
        if (!isAdded) return
        val c = 2.0.pow((prefContrast - 50) / 50.0).toFloat()
        val s = 2.0.pow((prefSat - 50) / 50.0).toFloat()
        val b = (prefBright - 50) * 2f
        val t = (1f - c) * 128f + b
        val cm = ColorMatrix().apply { setSaturation(s) }
        cm.postConcat(
            ColorMatrix(
                floatArrayOf(
                    c, 0f, 0f, 0f, t,
                    0f, c, 0f, 0f, t,
                    0f, 0f, c, 0f, t,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(cm) }
        cameraView.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
    }

    // ---------- réglages ----------
    private fun showSettings() {
        val v = layoutInflater.inflate(R.layout.dialog_settings, null)

        val btnRes = v.findViewById<Button>(R.id.sBtnRes)
        btnRes.text = "Résolution : ${reqW()}×${reqH()}   ›"
        btnRes.setOnClickListener { chooseResolution() }

        val sw = v.findViewById<SwitchCompat>(R.id.sSwFill)
        sw.isChecked = prefFill
        sw.setOnCheckedChangeListener { _, on -> prefFill = on; applyFit() }

        v.findViewById<Button>(R.id.sBtnRotate).setOnClickListener {
            prefRotation = (prefRotation + 90) % 360; applyFit()
        }
        v.findViewById<Button>(R.id.sBtnMirror).setOnClickListener {
            prefMirror = !prefMirror; applyFit()
        }

        val sbC = v.findViewById<SeekBar>(R.id.sSbContrast)
        val sbB = v.findViewById<SeekBar>(R.id.sSbBright)
        val sbS = v.findViewById<SeekBar>(R.id.sSbSat)
        fun bind(sb: SeekBar, initial: Int, store: (Int) -> Unit) {
            sb.progress = initial
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) { store(p); applyFilter() }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        bind(sbC, prefContrast) { prefContrast = it }
        bind(sbB, prefBright) { prefBright = it }
        bind(sbS, prefSat) { prefSat = it }

        fun setAll(c: Int, b: Int, s: Int) {
            prefContrast = c; prefBright = b; prefSat = s
            sbC.progress = c; sbB.progress = b; sbS.progress = s
            applyFilter()
        }
        v.findViewById<Button>(R.id.sBtnEnhance).setOnClickListener { setAll(66, 54, 60) }
        v.findViewById<Button>(R.id.sBtnReset).setOnClickListener { setAll(50, 50, 50) }

        v.findViewById<Button>(R.id.sBtnReconnect).setOnClickListener { restartApp(requireActivity()) }
        val btnMode = v.findViewById<Button>(R.id.sBtnMode)
        btnMode.text = "Mode d'affichage : ${modeNames[modeIndex()]}   ›"
        btnMode.setOnClickListener {
            prefs().edit().putInt("mode2", (modeIndex() + 1) % 4).commit()
            toast("Mode ${modeNames[modeIndex()]} : redémarrage…")
            restartApp(requireActivity())
        }
        v.findViewById<Button>(R.id.sBtnLog).setOnClickListener { showLog() }

        val perms = "Caméra : " + (if (granted(Manifest.permission.CAMERA)) "autorisée" else "REFUSÉE") +
            " | Micro : " + (if (granted(Manifest.permission.RECORD_AUDIO)) "autorisé" else "refusé")
        v.findViewById<TextView>(R.id.sTvDiag).text =
            "$perms\nTailles disponibles : ${sizesText.ifEmpty { "—" }}"

        AlertDialog.Builder(requireContext())
            .setTitle("Réglages")
            .setView(v)
            .setPositiveButton("Fermer", null)
            .show()
    }

    private fun chooseResolution() {
        val sizes = getAllPreviewSizes()?.sortedByDescending { it.width * it.height }
        if (sizes.isNullOrEmpty()) {
            toast("Branchez d'abord l'endoscope"); return
        }
        val labels = sizes.map { "${it.width} × ${it.height}" }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle("Résolution (redémarrage automatique)")
            .setItems(labels) { _, i ->
                prefs().edit().putInt("w", sizes[i].width).putInt("h", sizes[i].height).commit()
                toast("Résolution ${labels[i]} : redémarrage…")
                restartApp(requireActivity())
            }.show()
    }

    private fun showLog() {
        val text = try {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "threadtime", "-t", "800"))
            val all = p.inputStream.bufferedReader().readLines()
            val keys = listOf("AUSBC", "UVC", "libusb", "AndroidRuntime", "FATAL", "DEBUG", "endocam", "usb")
            val kept = all.filter { l -> keys.any { l.contains(it, ignoreCase = true) } }
            (if (kept.isNotEmpty()) kept else all).takeLast(150).joinToString("\n")
        } catch (e: Exception) {
            "Impossible de lire le journal : $e"
        }
        val tv = TextView(requireContext()).apply {
            this.text = "État : phase=$phase $errorMsg\nTailles : $sizesText\n\n$text"
            textSize = 10f
            setTextIsSelectable(true)
            setPadding(24, 24, 24, 24)
        }
        val sv = ScrollView(requireContext()).apply { addView(tv) }
        AlertDialog.Builder(requireContext())
            .setTitle("Journal technique")
            .setView(sv)
            .setPositiveButton("Partager") { _, _ ->
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, tv.text.toString())
                }
                startActivity(Intent.createChooser(send, "Envoyer le journal"))
            }
            .setNegativeButton("Fermer", null)
            .show()
    }

    // ---------- photo / vidéo ----------
    private fun outFile(ext: String): String {
        val dir = requireContext().getExternalFilesDir(null) ?: requireContext().filesDir
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.FRANCE).format(Date())
        return File(dir, "endo_$name.$ext").absolutePath
    }

    private fun takePhoto() {
        if (phase != 1) { toast("L'endoscope n'est pas encore connecté"); return }
        val path = outFile("jpg")
        val ctx = requireContext().applicationContext
        captureImage(object : ICaptureCallBack {
            override fun onBegin() {}
            override fun onError(error: String?) = toast("Photo impossible : $error")
            override fun onComplete(path2: String?) = saveToGallery(ctx, path2 ?: path, false)
        }, path)
    }

    private fun toggleVideo() {
        if (phase != 1) { toast("L'endoscope n'est pas encore connecté"); return }
        if (!recording) {
            val path = outFile("mp4")
            val ctx = requireContext().applicationContext
            captureVideoStart(object : ICaptureCallBack {
                override fun onBegin() { setRecording(true) }
                override fun onError(error: String?) { setRecording(false); toast("Vidéo impossible : $error") }
                override fun onComplete(path2: String?) {
                    setRecording(false)
                    saveToGallery(ctx, path2 ?: path, true)
                }
            }, path)
        } else {
            captureVideoStop()
        }
    }

    private fun setRecording(on: Boolean) {
        recording = on
        activity?.runOnUiThread {
            btnVideo.text = if (on) "■" else "●"
            updateUi()
        }
    }

    /** Copie le fichier dans la galerie (Pictures/EndoCam ou Movies/EndoCam), Android 10 et plus. */
    private fun saveToGallery(ctx: Context, path: String, video: Boolean) {
        val kind = if (video) "Vidéo" else "Photo"
        if (Build.VERSION.SDK_INT < 29) {
            toast("$kind enregistrée : $path"); return
        }
        Thread {
            try {
                val src = File(path)
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, src.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, if (video) "video/mp4" else "image/jpeg")
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        (if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/EndoCam"
                    )
                }
                val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val uri = ctx.contentResolver.insert(collection, values)
                if (uri == null) {
                    toast("$kind enregistrée : $path")
                } else {
                    ctx.contentResolver.openOutputStream(uri)?.use { out ->
                        src.inputStream().use { it.copyTo(out) }
                    }
                    src.delete()
                    toast("$kind enregistrée dans la galerie (dossier EndoCam)")
                }
            } catch (e: Exception) {
                toast("$kind enregistrée : $path")
            }
        }.start()
    }

    private fun toast(s: String) {
        activity?.let { a -> a.runOnUiThread { Toast.makeText(a, s, Toast.LENGTH_LONG).show() } }
    }
}
