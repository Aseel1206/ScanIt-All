package com.scanitall.app.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import com.google.mlkit.vision.common.InputImage
import com.scanitall.app.ScanApp
import com.scanitall.app.core.Payload
import com.scanitall.app.core.PayloadParser
import com.scanitall.app.core.PayloadType
import com.scanitall.app.data.Scan
import com.scanitall.app.data.Settings
import com.scanitall.app.data.Toggle
import com.scanitall.app.data.loadBitmap
import com.scanitall.app.scan.FoundCode
import com.scanitall.app.scan.Recognizers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

class ScanViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ScanApp
    var textMode by mutableStateOf(false)
    var batch by mutableStateOf(false)
    var batchCount by mutableIntStateOf(0)
    var results by mutableStateOf<List<Scan>>(emptyList())
    var ocrText by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)

    val paused get() = results.isNotEmpty() || ocrText != null || busy
    private var lastContent = ""
    private var lastSeen = 0L
    private var framesWithout = 0

    /**
     * Called for every analysed camera frame. A code counts once until it has clearly left the view: both some time and
     * several frames without it, so slow phones (few frames) and fast ones (brief misses) don't report it twice.
     */
    fun onCameraFrame(code: FoundCode?) {
        if (paused || textMode) return
        if (code == null) { framesWithout++; return }
        val now = System.currentTimeMillis()
        val repeat = code.content == lastContent && (now - lastSeen < 1500 || framesWithout < 8)
        lastContent = code.content
        lastSeen = now
        framesWithout = 0
        if (!repeat) deliver(listOf(code), fromCamera = true)
    }

    private fun deliver(codes: List<FoundCode>, fromCamera: Boolean) = viewModelScope.launch {
        val s = app.settings.flow.first()
        var scans = codes.map {
            val p = PayloadParser.parse(it.content, it.format)
            Scan(content = it.content, format = it.format, type = p.type.name, title = p.title, source = "SCAN")
        }
        if (s[Toggle.SAVE_HISTORY]) scans = scans.map { it.copy(id = app.db.scans().insert(it)) }
        if (s[Toggle.VIBRATE]) {
            app.getSystemService(Vibrator::class.java)
                ?.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
        }
        if (s[Toggle.BEEP]) beep()
        if (s[Toggle.AUTO_COPY]) app.copy(scans.first().content, sensitive = scans.first().type == PayloadType.WIFI.name)
        if (batch && fromCamera) {
            batchCount++
            app.say(scans.first().title)
        } else {
            results = scans
        }
    }

    private fun beep() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
            android.os.Handler(app.mainLooper).postDelayed(tone::release, 300)
        }
    }

    fun dismiss() {
        lastSeen = System.currentTimeMillis()
        framesWithout = 0
        results = emptyList()
        ocrText = null
    }

    private fun work(problem: String, block: suspend () -> Unit) = viewModelScope.launch {
        busy = true
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            app.say(problem)
        } finally {
            busy = false
        }
    }

    /** Looks for codes in a picture; if there are none (or in text mode), reads its text instead. */
    fun processImage(uri: Uri) = work("Couldn't read that image") {
        val bitmap = loadBitmap(app, uri)
        val codes = if (textMode) emptyList() else Recognizers.codes(bitmap)
        if (codes.isNotEmpty()) deliver(codes, fromCamera = false).join() else read(bitmap, "No code or text found in that image")
    }

    fun processPhoto(bitmap: Bitmap) = work("Couldn't read the text. Try again.") {
        read(bitmap, "No text found. Move closer and hold steady.")
    }

    private suspend fun read(bitmap: Bitmap, nothing: String) {
        val text = Recognizers.text(bitmap, app.settings.flow.first()[Toggle.HINDI]).text
        if (text.isBlank()) app.say(nothing) else ocrText = text
    }

    fun saveText(text: String) {
        app.scope.launch {
            app.db.scans().insert(
                Scan(content = text, format = "Text", type = PayloadType.TEXT.name, title = Payload.Text(text).title, source = "TEXT"),
            )
            app.say("Saved to history")
        }
        dismiss()
    }
}

private fun hasCamera(context: android.content.Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

@Composable
fun ScanScreen(vm: ScanViewModel, settings: Settings, onSettings: () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasCamera(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it; asked = true }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::processImage) }
    val pickImage = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    LifecycleResumeEffect(Unit) { granted = hasCamera(context); onPauseOrDispose { } }
    LaunchedEffect(Unit) { if (!granted && !asked) ask.launch(Manifest.permission.CAMERA) }

    // This screen is always dark, so the clock and battery icons must be light whatever the theme.
    val view = LocalView.current
    val light = MaterialTheme.colorScheme.surface.luminance() > .5f
    LifecycleResumeEffect(light) {
        val bars = context.activity()?.window?.let { WindowCompat.getInsetsController(it, view) }
        bars?.isAppearanceLightStatusBars = false
        onPauseOrDispose { bars?.isAppearanceLightStatusBars = light }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF08110F))) {
        if (granted) {
            Camera(vm, settings, pickImage, onSettings)
        } else {
            NoCamera(
                onAllow = {
                    if (asked) {
                        context.open(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    } else {
                        ask.launch(Manifest.permission.CAMERA)
                    }
                },
                openSettings = asked, onPick = pickImage,
            )
        }
        if (vm.busy) {
            // Dark backing keeps the spinner visible over white paper.
            CircularProgressIndicator(
                Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = .7f), CircleShape).padding(20.dp),
                color = Color.White,
            )
        }
    }
    if (vm.results.isNotEmpty()) ResultSheet(vm)
    vm.ocrText?.let { TextSheet(it, vm) }
}

@Composable
private fun NoCamera(onAllow: () -> Unit, openSettings: Boolean, onPick: () -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.CameraAlt, null, Modifier.size(48.dp), tint = Color.White)
        Text("Allow the camera to scan", color = Color.White, style = MaterialTheme.typography.titleLarge)
        Text(
            "Codes and text are read on your phone. You can also scan pictures you already have.",
            color = Color.White.copy(alpha = .8f), textAlign = TextAlign.Center,
        )
        Button(onAllow) { Text(if (openSettings) "Open app settings" else "Allow camera") }
        OutlinedButton(onPick) { Text("Scan a picture", color = Color.White) }
    }
}

@OptIn(ExperimentalGetImage::class)
@Composable
private fun Camera(vm: ScanViewModel, settings: Settings, onPick: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val main = remember { ContextCompat.getMainExecutor(context) }
    var torch by remember { mutableStateOf(false) }
    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS or CameraController.IMAGE_CAPTURE)
            imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
        }
    }
    DisposableEffect(owner) {
        controller.initializationFuture.addListener({
            // Tablets and laptops may only have a front camera.
            runCatching {
                if (!controller.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                    controller.cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA
                }
            }
        }, main)
        controller.bindToLifecycle(owner)
        onDispose { controller.unbind() }
    }
    val autoZoom = settings[Toggle.AUTO_ZOOM]
    DisposableEffect(autoZoom) {
        val executor = Executors.newSingleThreadExecutor()
        val scanner = Recognizers.barcodeScanner(
            if (!autoZoom) null else { ratio ->
                main.execute {
                    val z = controller.zoomState.value
                    if (z != null && !vm.paused) controller.setZoomRatio(ratio.coerceIn(z.minZoomRatio, z.maxZoomRatio))
                }
                true
            },
        )
        controller.setImageAnalysisAnalyzer(executor) { proxy ->
            val image = proxy.image
            if (image == null || vm.paused || vm.textMode) {
                proxy.close()
                return@setImageAnalysisAnalyzer
            }
            val rotation = proxy.imageInfo.rotationDegrees
            val sideways = rotation % 180 != 0
            val cx = (if (sideways) proxy.height else proxy.width) / 2
            val cy = (if (sideways) proxy.width else proxy.height) / 2
            scanner.process(InputImage.fromMediaImage(image, rotation))
                .addOnSuccessListener { found ->
                    // With several codes in view, take the one nearest the middle.
                    val nearest = found.filter { !it.rawValue.isNullOrEmpty() }.minByOrNull { b ->
                        val r = b.boundingBox
                        if (r == null) Int.MAX_VALUE else (r.centerX() - cx).let { it * it } + (r.centerY() - cy).let { it * it }
                    }
                    vm.onCameraFrame(nearest?.let(Recognizers::toFound))
                }
                .addOnCompleteListener { proxy.close() }
        }
        onDispose {
            controller.clearImageAnalysisAnalyzer()
            scanner.close()
            executor.shutdown()
        }
    }
    LifecycleResumeEffect(Unit) { onPauseOrDispose { torch = false; controller.enableTorch(false) } }

    AndroidView(
        { PreviewView(it).apply { this.controller = controller; scaleType = PreviewView.ScaleType.FILL_CENTER } },
        Modifier.fillMaxSize(),
    )
    ScanFrame(vm.textMode)

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CameraButton(if (torch) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff, if (torch) "Turn light off" else "Turn light on", torch) {
                torch = !torch
                controller.enableTorch(torch)
            }
            CameraButton(Icons.Outlined.Image, "Scan a picture", onClick = onPick)
            if (!vm.textMode) {
                CameraButton(Icons.Outlined.Layers, if (vm.batch) "Stop scanning many" else "Scan many in a row", vm.batch) {
                    vm.batch = !vm.batch
                    vm.batchCount = 0
                }
            }
            Spacer(Modifier.weight(1f))
            CameraButton(Icons.Outlined.Settings, "Settings", onClick = onSettings)
        }
        Spacer(Modifier.weight(1f))
        Text(
            when {
                vm.textMode -> "Fill the frame with the text, then tap the button"
                vm.batch -> "${vm.batchCount} scanned. Keep going, results are in History"
                else -> "Point at a QR code or barcode"
            },
            Modifier.background(Color.Black.copy(alpha = .55f), CircleShape).padding(horizontal = 16.dp, vertical = 8.dp),
            color = Color.White, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
        )
        if (vm.textMode) {
            LargeFloatingActionButton(
                {
                    if (!vm.busy) {
                        controller.takePicture(main, object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                val bitmap = runCatching { image.use(::upright) }.getOrNull()
                                if (bitmap == null) context.say("Couldn't take the photo. Try again.") else vm.processPhoto(bitmap)
                            }
                            override fun onError(e: ImageCaptureException) = context.say("Couldn't take the photo. Try again.")
                        })
                    }
                },
                Modifier.padding(top = 16.dp), shape = CircleShape,
            ) { Icon(Icons.Outlined.CameraAlt, "Read text", Modifier.size(36.dp)) }
        }
        Surface(Modifier.padding(top = 16.dp), shape = CircleShape, color = Color.Black.copy(alpha = .55f)) {
            Row(Modifier.padding(4.dp)) {
                ModeButton("Code", !vm.textMode) { vm.textMode = false }
                ModeButton("Text", vm.textMode) { vm.textMode = true }
            }
        }
    }
}

private fun upright(image: ImageProxy): Bitmap {
    val b = image.toBitmap()
    val scale = (3000f / maxOf(b.width, b.height)).coerceAtMost(1f)
    val m = Matrix().apply { postScale(scale, scale); postRotate(image.imageInfo.rotationDegrees.toFloat()) }
    return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
}

@Composable
private fun ModeButton(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) Button(onClick) { Text(label) } else TextButton(onClick) { Text(label, color = Color.White) }
}

@Composable
private fun CameraButton(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    IconButton(
        onClick,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (active) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = .55f),
            contentColor = if (active) MaterialTheme.colorScheme.onPrimary else Color.White,
        ),
    ) { Icon(icon, label) }
}

@Composable
private fun ScanFrame(textMode: Boolean) {
    val beam by rememberInfiniteTransition(label = "beam")
        .animateFloat(.08f, .92f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "beam")
    Canvas(Modifier.fillMaxSize()) {
        val side = minOf(size.width * .74f, size.height * .5f)
        val box = if (textMode) Size(size.width * .9f, size.height * .5f) else Size(side, side)
        val r = Rect(Offset((size.width - box.width) / 2, (size.height - box.height) * .42f), box)
        val round = 24.dp.toPx()
        drawPath(
            Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(Offset.Zero, size))
                addRoundRect(RoundRect(r, CornerRadius(round)))
            },
            Color.Black.copy(alpha = .4f),
        )
        val arm = 28.dp.toPx()
        val stroke = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
        for (left in listOf(true, false)) for (top in listOf(true, false)) {
            val x = if (left) r.left else r.right
            val y = if (top) r.top else r.bottom
            val dx = if (left) 1 else -1
            val dy = if (top) 1 else -1
            drawPath(
                Path().apply {
                    moveTo(x, y + dy * (round + arm)); lineTo(x, y + dy * round)
                    quadraticTo(x, y, x + dx * round, y); lineTo(x + dx * (round + arm), y)
                },
                Color.White, style = stroke,
            )
        }
        if (!textMode) {
            val y = r.top + r.height * beam
            drawLine(Color(0xFF4FE3C1), Offset(r.left + round, y), Offset(r.right - round, y), 3.dp.toPx(), StrokeCap.Round)
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ResultSheet(vm: ScanViewModel) {
    var index by remember(vm.results) { mutableIntStateOf(0) }
    val scan = vm.results.getOrNull(index) ?: return
    val payload = remember(scan) { PayloadParser.parse(scan.content, scan.format) }
    ModalBottomSheet(vm::dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (vm.results.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ index-- }, enabled = index > 0) { Text("Previous") }
                    Text("Code ${index + 1} of ${vm.results.size}")
                    TextButton({ index++ }, enabled = index < vm.results.lastIndex) { Text("Next") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(iconFor(scan.type), null, tint = MaterialTheme.colorScheme.primary)
                Column {
                    Text(payload.type.label, style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (scan.id == 0L) "${scan.format}, not saved" else "${scan.format}, saved to history",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            PayloadContent(payload, scan.content)
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextSheet(initial: String, vm: ScanViewModel) {
    val context = LocalContext.current
    var text by rememberSaveable(initial) { mutableStateOf(initial) }
    ModalBottomSheet(vm::dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Text found", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 120.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ vm.saveText(text) }, enabled = text.isNotBlank()) { Text("Save") }
                OutlinedButton({ context.copy(text) }) { Text("Copy") }
                OutlinedButton({ context.shareText(text) }) { Text("Share") }
            }
        }
    }
}
