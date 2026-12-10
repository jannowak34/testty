package pl.mojlauncher

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

const val KEEP_PKG = "com.google.android.keep"

class MainActivity : ComponentActivity() {
    private lateinit var host: AppWidgetHost
    private lateinit var awm: AppWidgetManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        awm = AppWidgetManager.getInstance(this)
        host = AppWidgetHost(this, 1024)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    LauncherScreen(host, awm)
                }
            }
        }
    }

    override fun onStart() { super.onStart(); host.startListening() }
    override fun onStop() { super.onStop(); host.stopListening() }
}

data class AppItem(val label: String, val pkg: String)

fun loadApps(ctx: Context): List<AppItem> {
    val pm = ctx.packageManager
    val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(i, 0)
        .map { AppItem(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
        .filter { it.pkg != ctx.packageName }
        .distinctBy { it.pkg }
        .sortedBy { it.label.lowercase() }
}

fun launchApp(ctx: Context, pkg: String) {
    ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { ctx.startActivity(it) }
}

/** Keep nie ma publicznego API dla kont prywatnych - używamy intentu "Udostępnij". */
fun saveToKeep(ctx: Context, text: String) {
    val i = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        setPackage(KEEP_PKG)
    }
    try { ctx.startActivity(i) } catch (e: ActivityNotFoundException) {
        Toast.makeText(ctx, "Nie znaleziono Google Keep", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun AppIcon(pkg: String, size: Dp) {
    val ctx = LocalContext.current
    val bmp = remember(pkg) {
        runCatching {
            ctx.packageManager.getApplicationIcon(pkg).toBitmap(128, 128).asImageBitmap()
        }.getOrNull()
    }
    if (bmp != null) Image(bmp, contentDescription = null, modifier = Modifier.size(size))
    else Spacer(Modifier.size(size))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LauncherScreen(host: AppWidgetHost, awm: AppWidgetManager) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE) }

    var drawer by remember { mutableStateOf(false) }
    var favs by remember { mutableStateOf(prefs.getStringSet("favs", emptySet())!!.toSet()) }
    var widgetId by remember { mutableIntStateOf(prefs.getInt("keep_widget", -1)) }
    var pendingId by remember { mutableIntStateOf(-1) }
    var note by remember { mutableStateOf("") }

    fun toggleFav(pkg: String) {
        favs = if (pkg in favs) favs - pkg else favs + pkg
        prefs.edit().putStringSet("favs", favs).apply()
    }

    fun saveWidget(id: Int) {
        widgetId = id
        prefs.edit().putInt("keep_widget", id).apply()
    }

    val bindLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) saveWidget(pendingId)
        else host.deleteAppWidgetId(pendingId)
    }

    fun addKeepWidget() {
        val provider = awm.installedProviders.firstOrNull { it.provider.packageName == KEEP_PKG }
        if (provider == null) {
            Toast.makeText(ctx, "Brak widżetu Google Keep (zainstaluj aplikację)", Toast.LENGTH_LONG).show()
            return
        }
        val id = host.allocateAppWidgetId()
        pendingId = id
        if (awm.bindAppWidgetIdIfAllowed(id, provider.provider)) {
            saveWidget(id)
        } else {
            bindLauncher.launch(
                Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider.provider)
                }
            )
        }
    }

    fun removeWidget() {
        if (widgetId != -1) host.deleteAppWidgetId(widgetId)
        saveWidget(-1)
    }

    val now by produceState(LocalDateTime.now()) {
        while (true) { value = LocalDateTime.now(); delay(15_000) }
    }

    BackHandler(enabled = drawer) { drawer = false }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.35f))
            .pointerInput(Unit) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = { if (total < -120f) drawer = true }
                ) { _, d -> total += d }
            }
            .safeDrawingPadding()
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            // Zegar
            Text(
                now.format(DateTimeFormatter.ofPattern("HH:mm")),
                fontSize = 64.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Light
            )
            Text(
                now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale("pl"))),
                fontSize = 16.sp
            )
            Spacer(Modifier.height(12.dp))

            // Widżet Google Keep
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val info = if (widgetId != -1) awm.getAppWidgetInfo(widgetId) else null
                if (info != null) {
                    Column {
                        AndroidView(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            factory = { c -> host.createView(c, widgetId, info) }
                        )
                        TextButton(onClick = { removeWidget() }) { Text("Usuń widżet Keep") }
                    }
                } else {
                    Button(onClick = { addKeepWidget() }, modifier = Modifier.align(Alignment.Center)) {
                        Text("Dodaj widżet Google Keep")
                    }
                }
            }

            // Szybka notatka -> Keep
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = note, onValueChange = { note = it },
                    placeholder = { Text("Szybka notatka…") },
                    modifier = Modifier.weight(1f), maxLines = 3
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = {
                    if (note.isNotBlank()) { saveToKeep(ctx, note.trim()); note = "" }
                }) { Text("Do Keep") }
            }
            Spacer(Modifier.height(12.dp))

            // Dock
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                favs.take(5).forEach { pkg ->
                    Box(Modifier.clickable { launchApp(ctx, pkg) }.padding(8.dp)) {
                        AppIcon(pkg, 52.dp)
                    }
                }
                TextButton(onClick = { drawer = true }) { Text("Aplikacje ▲") }
            }
        }

        // Szuflada aplikacji
        if (drawer) {
            var query by remember { mutableStateOf("") }
            val apps = remember { loadApps(ctx) }
            val filtered = apps.filter { it.label.contains(query, ignoreCase = true) }

            Surface(Modifier.fillMaxSize(), color = Color.Black.copy(alpha = 0.88f)) {
                Column(Modifier.padding(12.dp)) {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        placeholder = { Text("Szukaj aplikacji (Enter = uruchom pierwszą)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = {
                            filtered.firstOrNull()?.let { launchApp(ctx, it.pkg); drawer = false }
                        }),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyVerticalGrid(columns = GridCells.Fixed(4), modifier = Modifier.fillMaxSize()) {
                        items(filtered, key = { it.pkg }) { app ->
                            Column(
                                Modifier
                                    .combinedClickable(
                                        onClick = { launchApp(ctx, app.pkg); drawer = false },
                                        onLongClick = {
                                            toggleFav(app.pkg)
                                            Toast.makeText(
                                                ctx,
                                                if (app.pkg in favs) "Dodano do docka" else "Usunięto z docka",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    )
                                    .padding(6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                AppIcon(app.pkg, 48.dp)
                                Text(
                                    app.label, fontSize = 11.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
