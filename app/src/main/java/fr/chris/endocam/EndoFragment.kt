package fr.chris.endocam

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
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
    private lateinit var container: ViewGroup
    private lateinit var info: TextView
    private lateinit var btnVideo: Button
    private var recording = false
    private var rotation = 0f
    private var mirrored = false

    override fun getRootView(inflater: LayoutInflater, container: ViewGroup?): View {
        val v = inflater.inflate(R.layout.fragment_endo, container, false)
        cameraView = v.findViewById(R.id.cameraView)
        this.container = v.findViewById(R.id.cameraContainer)
        info = v.findViewById(R.id.info)
        btnVideo = v.findViewById(R.id.btnVideo)

        v.findViewById<Button>(R.id.btnRes).setOnClickListener { chooseResolution() }
        v.findViewById<Button>(R.id.btnPhoto).setOnClickListener { takePhoto() }
        btnVideo.setOnClickListener { toggleVideo() }
        v.findViewById<Button>(R.id.btnRotate).setOnClickListener {
            rotation = (rotation + 90f) % 360f
            cameraView.rotation = rotation
        }
        v.findViewById<Button>(R.id.btnMirror).setOnClickListener {
            mirrored = !mirrored
            cameraView.scaleX = if (mirrored) -1f else 1f
        }
        return v
    }

    override fun getCameraView(): IAspectRatio = cameraView
    override fun getCameraViewContainer(): ViewGroup = container

    // MJPEG + grande résolution demandée au départ ; la meilleure taille réellement
    // supportée est ensuite sélectionnée dès l'ouverture de la caméra.
    override fun getCameraRequest(): CameraRequest =
        CameraRequest.Builder()
            .setPreviewWidth(1920)
            .setPreviewHeight(1080)
            .setPreviewFormat(CameraRequest.PreviewFormat.FORMAT_MJPEG)
            .setRawPreviewData(false)
            .create()

    override fun onCameraState(
        self: MultiCameraClient.ICamera,
        code: ICameraStateCallBack.State,
        msg: String?
    ) {
        when (code) {
            ICameraStateCallBack.State.OPENED -> {
                val best = getAllPreviewSizes()?.maxByOrNull { it.width * it.height }
                if (best != null) {
                    updateResolution(best.width, best.height)
                    info.text = "${best.width} × ${best.height} (MJPEG)"
                }
            }
            ICameraStateCallBack.State.CLOSED -> info.text = "Caméra déconnectée"
            ICameraStateCallBack.State.ERROR -> info.text = "Erreur : ${msg ?: ""}"
        }
    }

    private fun chooseResolution() {
        val sizes = getAllPreviewSizes()?.sortedByDescending { it.width * it.height }
        if (sizes.isNullOrEmpty()) {
            toast("Aucune caméra ouverte"); return
        }
        val labels = sizes.map { "${it.width} × ${it.height}" }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle("Résolution")
            .setItems(labels) { _, i ->
                updateResolution(sizes[i].width, sizes[i].height)
                info.text = "${labels[i]} (MJPEG)"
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
