package fr.chris.endocam

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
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

class EndoFragment : CameraFragment() {

    private lateinit var cameraView: AspectRatioTextureView
    private lateinit var cameraBox: ViewGroup
    private lateinit var info: TextView
    private lateinit var btnVideo: Button
    private var recording = false
    private var rotationDeg = 0f
    private var mirrored = false
    private var sizesText = ""
    private var stateText = "en attente de la caméra…"

    private val modeNames = listOf("OpenGL + MJPEG", "Normal + MJPEG", "OpenGL + YUYV", "Normal + YUYV")

    private fun endoPrefs() = requireContext().getSharedPreferences("endo", Context.MODE_PRIVATE)
    private fun modeIndex() = endoPrefs().getInt("mode", 0).coerceIn(0, 3)
    private fun reqW() = endoPrefs().getInt("w", 640)
    private fun reqH() = endoPrefs().getInt("h", 480)

    override fun getRootView(inflater: LayoutInflater, container: ViewGroup?): View {
        val v = inflater.inflate(R.layout.fragment_endo, container, false)
        cameraView = v.findViewById(R.id.cameraView)
        cameraBox = v.findViewById(R.id.cameraContainer)
        info = v.findViewById(R.id.info)
        btnVideo = v.findViewById(R.id.btnVideo)

        v.findViewById<Button>(R.id.btnRes).setOnClickListener { chooseResolution() }
        v.findViewById<Button>(R.id.btnMode).setOnClickListener { nextMode() }
        v.findViewById<Button>(R.id.btnPhoto).setOnClickListener { takePhoto() }
        btnVideo.setOnClickListener { toggleVideo() }
        v.findViewById<Button>(R.id.btnRotate).setOnClickListener {
            rotationDeg = (rotationDeg + 90f) % 360f
            cameraView.rotation = rotationDeg
        }
        v.findViewById<Button>(R.id.btnMirror).setOnClickListener {
            mirrored = !mirrored
            cameraView.scaleX = if (mirrored) -1f else 1f
        }
        refreshInfo()
        return v
    }

    override fun getCameraView(): IAspectRatio = cameraView
    override fun getCameraViewContainer(): ViewGroup = cameraBox

    // La taille et le mode sont demandés AU DÉMARRAGE (méthode la plus fiable
    // d'après les retours d'utilisateurs de la bibliothèque), puis l'activité
    // est relancée quand on change de taille ou de mode.
    override fun getCameraRequest(): CameraRequest {
        val m = modeIndex()
        val render = if (m == 1 || m == 3) CameraRequest.RenderMode.NORMAL else CameraRequest.RenderMode.OPENGL
        val format = if (m >= 2) CameraRequest.PreviewFormat.FORMAT_YUYV else CameraRequest.PreviewFormat.FORMAT_MJPEG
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
                val sizes = getAllPreviewSizes()
                sizesText = sizes?.joinToString { "${it.width}×${it.height}" } ?: "inconnues"
                stateText = "caméra ouverte"
            }
            ICameraStateCallBack.State.CLOSED -> stateText = "caméra fermée"
            ICameraStateCallBack.State.ERROR -> stateText = "ERREUR : ${msg ?: "?"}"
            else -> stateText = code.toString()
        }
        activity?.runOnUiThread { refreshInfo() }
    }

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(requireContext(), p) == PackageManager.PERMISSION_GRANTED

    private fun refreshInfo() {
        val perms = "Caméra : " + (if (granted(Manifest.permission.CAMERA)) "autorisée" else "REFUSÉE") +
            " | Micro : " + (if (granted(Manifest.permission.RECORD_AUDIO)) "autorisé" else "refusé")
        info.text = "Mode : ${modeNames[modeIndex()]} | demandé ${reqW()}×${reqH()}\n" +
            "$perms\nÉtat : $stateText" +
            (if (sizesText.isNotEmpty()) "\nTailles : $sizesText" else "")
    }

    private fun nextMode() {
        endoPrefs().edit().putInt("mode", (modeIndex() + 1) % 4).apply()
        requireActivity().recreate()
    }

    private fun chooseResolution() {
        val sizes = getAllPreviewSizes()?.sortedByDescending { it.width * it.height }
        if (sizes.isNullOrEmpty()) {
            toast("Aucune caméra ouverte"); return
        }
        val labels = sizes.map { "${it.width} × ${it.height}" }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle("Résolution (l'appli redémarre)")
            .setItems(labels) { _, i ->
                endoPrefs().edit().putInt("w", sizes[i].width).putInt("h", sizes[i].height).apply()
                requireActivity().recreate()
            }.show()
    }

    private fun outFile(ext: String): String {
        val dir = requireContext().getExternalFilesDir(null) ?: requireContext().filesDir
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.FRANCE).format(Date())
        return File(dir, "endo_$name.$ext").absolutePath
    }

    private fun takePhoto() {
        captureImage(object : ICaptureCallBack {
            override fun onBegin() {}
            override fun onError(error: String?) = toast("Erreur photo : $error")
            override fun onComplete(path: String?) = toast("Photo : $path")
        }, outFile("jpg"))
    }

    private fun toggleVideo() {
        if (!recording) {
            captureVideoStart(object : ICaptureCallBack {
                override fun onBegin() { recording = true; btnVideo.text = "Stop" }
                override fun onError(error: String?) {
                    recording = false; btnVideo.text = "Vidéo"; toast("Erreur vidéo : $error")
                }
                override fun onComplete(path: String?) {
                    recording = false; btnVideo.text = "Vidéo"; toast("Vidéo : $path")
                }
            }, outFile("mp4"))
        } else {
            captureVideoStop()
        }
    }

    private fun toast(s: String) {
        activity?.runOnUiThread { Toast.makeText(requireContext(), s, Toast.LENGTH_LONG).show() }
    }
}
