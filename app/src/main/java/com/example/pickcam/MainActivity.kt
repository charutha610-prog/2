package com.example.pickcam

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

/**
 * Simple camera app.
 *  - Opened from the launcher: take photo / record video / pick from gallery, result is shown on screen.
 *  - Opened by another app (IMAGE_CAPTURE / VIDEO_CAPTURE intent, e.g. Chrome's file upload
 *    "Camera" option): the photo/video you capture OR pick from the gallery is returned to that app.
 */
class MainActivity : ComponentActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var resultLayer: FrameLayout
    private lateinit var resultImage: ImageView
    private lateinit var resultVideo: VideoView
    private lateinit var photoBtn: Button
    private lateinit var videoBtn: Button
    private lateinit var galleryBtn: Button

    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null

    private val wantsVideo get() = intent?.action == MediaStore.ACTION_VIDEO_CAPTURE
    private val wantsImage get() =
        intent?.action == MediaStore.ACTION_IMAGE_CAPTURE ||
            intent?.action == MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
    private val fromIntent get() = wantsVideo || wantsImage

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasCameraPermission()) startCamera()
            else Toast.makeText(this, "Camera permission is needed", Toast.LENGTH_LONG).show()
        }

    private val pickLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            uri?.let { onPicked(it) }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        if (hasCameraPermission()) startCamera()
        else permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }

    // ---------- UI (built in code, no layout xml needed) ----------

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        previewView = PreviewView(this)
        root.addView(previewView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        photoBtn = Button(this).apply { text = "Photo"; setOnClickListener { takePhoto() } }
        videoBtn = Button(this).apply { text = "Record"; setOnClickListener { toggleRecording() } }
        galleryBtn = Button(this).apply { text = "Gallery"; setOnClickListener { openGallery() } }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(16, 16, 16, 48)
            addView(galleryBtn)
            addView(photoBtn)
            addView(videoBtn)
        }
        root.addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))

        if (wantsVideo) photoBtn.visibility = View.GONE
        if (wantsImage) videoBtn.visibility = View.GONE

        // Result viewer (used when the app is opened on its own)
        resultLayer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        resultImage = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        resultVideo = VideoView(this)
        resultLayer.addView(resultImage, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        resultLayer.addView(resultVideo, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        val back = Button(this).apply {
            text = "Back to camera"
            setOnClickListener {
                resultVideo.stopPlayback()
                resultLayer.visibility = View.GONE
            }
        }
        resultLayer.addView(back, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START))
        root.addView(resultLayer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        setContentView(root)
    }

    // ---------- Camera ----------

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun hasAudioPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val image = ImageCapture.Builder().build()
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.HD))
                .build()
            val video = VideoCapture.withOutput(recorder)
            val selector = CameraSelector.DEFAULT_BACK_CAMERA

            provider.unbindAll()
            try {
                when {
                    wantsImage -> provider.bindToLifecycle(this, selector, preview, image)
                    wantsVideo -> provider.bindToLifecycle(this, selector, preview, video)
                    else -> provider.bindToLifecycle(this, selector, preview, image, video)
                }
                imageCapture = image
                videoCapture = video
            } catch (e: Exception) {
                // Some phones can't run all 3 at once: fall back to photo only
                try {
                    provider.unbindAll()
                    provider.bindToLifecycle(this, selector, preview, image)
                    imageCapture = image
                    videoCapture = null
                    videoBtn.visibility = View.GONE
                } catch (e2: Exception) {
                    Toast.makeText(this, "Camera error: ${e2.message}", Toast.LENGTH_LONG).show()
                }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun takePhoto() {
        val capture = imageCapture ?: return
        val file = File(cacheDir, "photo_${System.currentTimeMillis()}.jpg")
        capture.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) = deliver(file, false)
                override fun onError(e: ImageCaptureException) {
                    Toast.makeText(this@MainActivity, "Photo failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    @SuppressLint("MissingPermission")
    private fun toggleRecording() {
        val active = recording
        if (active != null) {
            active.stop()
            recording = null
            videoBtn.text = "Record"
            return
        }
        val vc = videoCapture ?: return
        val file = File(cacheDir, "video_${System.currentTimeMillis()}.mp4")
        var pending = vc.output.prepareRecording(this, FileOutputOptions.Builder(file).build())
        if (hasAudioPermission()) pending = pending.withAudioEnabled()
        recording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
            if (event is VideoRecordEvent.Finalize) {
                if (!event.hasError()) deliver(file, true)
                else Toast.makeText(this, "Recording failed", Toast.LENGTH_LONG).show()
            }
        }
        videoBtn.text = "Stop"
    }

    // ---------- Gallery ----------

    private fun openGallery() {
        val type = when {
            wantsImage -> ActivityResultContracts.PickVisualMedia.ImageOnly
            wantsVideo -> ActivityResultContracts.PickVisualMedia.VideoOnly
            else -> ActivityResultContracts.PickVisualMedia.ImageAndVideo
        }
        pickLauncher.launch(PickVisualMediaRequest(type))
    }

    private fun onPicked(uri: Uri) {
        val isVideo = contentResolver.getType(uri)?.startsWith("video") == true
        val file = File(cacheDir, "pick_${System.currentTimeMillis()}." + if (isVideo) "mp4" else "jpg")
        contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
        deliver(file, isVideo)
    }

    // ---------- Result ----------

    private fun deliver(file: File, isVideo: Boolean) {
        if (fromIntent) returnToCaller(file, isVideo) else showResult(file, isVideo)
    }

    private fun showResult(file: File, isVideo: Boolean) {
        resultLayer.visibility = View.VISIBLE
        if (isVideo) {
            resultImage.visibility = View.GONE
            resultVideo.visibility = View.VISIBLE
            resultVideo.setVideoURI(Uri.fromFile(file))
            resultVideo.setOnPreparedListener { it.isLooping = true; resultVideo.start() }
        } else {
            resultVideo.visibility = View.GONE
            resultImage.visibility = View.VISIBLE
            resultImage.setImageBitmap(BitmapFactory.decodeFile(file.absolutePath))
        }
    }

    @Suppress("DEPRECATION")
    private fun returnToCaller(file: File, isVideo: Boolean) {
        val out = intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)
        when {
            out != null -> {
                contentResolver.openOutputStream(out)?.use { o -> file.inputStream().use { it.copyTo(o) } }
                setResult(RESULT_OK)
            }
            !isVideo -> {
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                val thumb = BitmapFactory.decodeFile(file.absolutePath, opts)
                setResult(RESULT_OK, Intent().putExtra("data", thumb))
            }
            else -> {
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                setResult(RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
        }
        finish()
    }
}
