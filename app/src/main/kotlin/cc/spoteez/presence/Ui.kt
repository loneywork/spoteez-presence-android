package cc.spoteez.presence

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val light = lightColorScheme(
    primary = Color(0xFF1C1C1B), onPrimary = Color.White,
    secondary = Color(0xFF058A3B), secondaryContainer = Color(0xFFE5F6EB), onSecondaryContainer = Color(0xFF04592A),
    background = Color(0xFFFBFBFA), onBackground = Color(0xFF1C1C1B),
    surface = Color(0xFFFBFBFA), onSurface = Color(0xFF1C1C1B), onSurfaceVariant = Color(0xFF6A6966),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFF3F2EF),
    outline = Color(0xFFA8A7A3), outlineVariant = Color(0xFFEAE9E5),
    tertiaryContainer = Color(0xFFFBF3DB), onTertiaryContainer = Color(0xFF6E4A00), error = Color(0xFFB4322F),
)

private val dark = darkColorScheme(
    primary = Color(0xFFECECEA), onPrimary = Color(0xFF131312),
    secondary = Color(0xFF3DDC7A), secondaryContainer = Color(0xFF15301F), onSecondaryContainer = Color(0xFF9BEFB9),
    background = Color(0xFF131312), onBackground = Color(0xFFECECEA),
    surface = Color(0xFF131312), onSurface = Color(0xFFECECEA), onSurfaceVariant = Color(0xFF9B9A96),
    surfaceContainer = Color(0xFF1B1B1A), surfaceContainerHigh = Color(0xFF222220), surfaceContainerHighest = Color(0xFF2A2A28),
    outline = Color(0xFF6D6C69), outlineVariant = Color(0xFF2A2A28),
    tertiaryContainer = Color(0xFF332A17), onTertiaryContainer = Color(0xFFE2B65C), error = Color(0xFFF08A85),
)

@Composable
fun PresenceTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box {
                content()
                // Keeps scrolled text from running into the clock.
                Spacer(
                    Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars)
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f)),
                )
            }
        }
    }

private const val BOT = "https://t.me/SpoTEEZbot"

@Composable
private fun Page(content: @Composable () -> Unit) = Column(
    Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).safeDrawingPadding().padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
) { content() }

/** Lists scroll under the system bars instead of being cut off by them. */
@Composable
private fun pagePadding(): PaddingValues {
    val bars = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Horizontal).asPaddingValues()
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = bars.calculateStartPadding(direction) + 24.dp, end = bars.calculateEndPadding(direction) + 24.dp,
        top = bars.calculateTopPadding() + 16.dp, bottom = bars.calculateBottomPadding() + 24.dp,
    )
}

@Composable
private fun Brand() = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Image(painterResource(R.drawable.teez), null, Modifier.size(32.dp))
    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Title(text: String) = Text(
    text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
)

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Notice(
    text: String, action: String? = null, second: String? = null, onSecond: () -> Unit = {}, onAction: () -> Unit = {},
) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.tertiaryContainer).padding(14.dp),
) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
    if (action != null) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            listOfNotNull(action to onAction, second?.let { it to onSecond }).forEach { (label, click) ->
                TextButton(click, contentPadding = PaddingValues(0.dp)) {
                    Text(label, color = MaterialTheme.colorScheme.onTertiaryContainer, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

private fun Context.clipboardText(): String =
    getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()

@Composable
fun ConnectScreen(onDone: () -> Unit = {}) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    var token by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }

    fun connect(text: String) {
        if (busy) return
        // People paste the bot's whole message.
        val value = Regex("stu_[A-Za-z0-9_-]+").find(text)?.value
        if (value == null) {
            error = R.string.error_token
            return
        }
        busy = true
        scope.launch {
            val (reply, me) = app.sender.check(value)
            busy = false
            when {
                me != null -> {
                    app.connect(value, me)
                    onDone()
                }
                reply.code == 401 -> error = R.string.error_token
                else -> error = R.string.error_network
            }
        }
    }

    Page {
        Brand()
        Title(stringResource(R.string.connect_title))
        Muted(stringResource(R.string.connect_text))
        Column {
            listOf(R.string.connect_step1, R.string.connect_step2, R.string.connect_step3).forEachIndexed { i, step ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("${i + 1}", color = MaterialTheme.colorScheme.outline)
                    Text(stringResource(step))
                }
            }
        }
        OutlinedButton({ context.open(Intent(Intent.ACTION_VIEW, Uri.parse(BOT))) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.open_bot))
        }
        Button({ connect(context.clipboardText()) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !busy) {
            Text(stringResource(if (busy) R.string.connecting else R.string.paste_and_connect))
        }
        OutlinedTextField(
            token,
            {
                val pasted = it.length > token.length + 10
                token = it
                error = null
                if (pasted) connect(it)
            },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.token_by_hand)) },
            singleLine = true,
            isError = error != null,
            supportingText = { Text(stringResource(error ?: R.string.connect_reuse)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { connect(token) }),
        )
    }
}

@Composable
fun AccessScreen(showHelp: Boolean, onOpen: () -> Unit, onAppInfo: () -> Unit) = Page {
    Brand()
    Title(stringResource(R.string.access_title))
    Muted(stringResource(R.string.access_text))
    Column {
        listOf(R.string.access_reads, R.string.access_browser, R.string.access_never).forEach {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(stringResource(it), Modifier.padding(vertical = 12.dp))
        }
    }
    Button(onOpen, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.open_settings)) }
    if (showHelp) {
        Text(stringResource(R.string.restricted_title), fontWeight = FontWeight.SemiBold)
        Notice(stringResource(R.string.restricted_text), stringResource(R.string.open_app_info), onAction = onAppInfo)
    }
}

private data class AppRow(val pkg: String, val label: String, val icon: Drawable?)

@Composable
private fun appRows(packages: Set<String>?): List<AppRow>? {
    val pm = LocalContext.current.packageManager
    return produceState<List<AppRow>?>(null, packages) {
        value = withContext(Dispatchers.IO) {
            val wanted = packages ?: pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .mapTo(HashSet()) { it.activityInfo.packageName }
            wanted.mapNotNull { pkg ->
                runCatching {
                    val info = pm.getApplicationInfo(pkg, 0)
                    AppRow(pkg, pm.getApplicationLabel(info).toString(), pm.getApplicationIcon(info))
                }.getOrNull()
            }.sortedBy { it.label.lowercase() }
        }
    }.value
}

@Composable
fun HomeScreen(canNotify: Boolean, onAllowNotices: () -> Unit, onReplaceToken: () -> Unit, onAdd: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val settings by app.store.settings.flow.collectAsStateWithLifecycle()
    val live by app.live.collectAsStateWithLifecycle()
    val problems by app.sender.problem.collectAsStateWithLifecycle()
    var leaving by rememberSaveable { mutableStateOf(false) }
    val browsers by app.browsers.collectAsStateWithLifecycle()
    val rules = settings.rules(browsers)
    val shown = remember(settings.seen, settings.modes) { Apps.known - Apps.browsers + settings.seen + settings.modes.keys }
    val rows = appRows(shown).orEmpty()

    fun choose(pkg: String, mode: AppMode) {
        app.setMode(pkg, mode)
        Notices.cancelAsk(context, pkg)
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = pagePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Brand() }
        items(problems.sorted()) { p ->
            when (p) {
                Problem.OFFLINE -> Notice(stringResource(R.string.problem_offline))
                Problem.SERVER -> Notice(stringResource(R.string.problem_server))
                Problem.BAD_TOKEN -> Notice(stringResource(R.string.problem_token), stringResource(R.string.replace_token), onAction = onReplaceToken)
                Problem.LASTFM -> Notice(stringResource(R.string.problem_lastfm), stringResource(R.string.open_bot)) {
                    context.open(Intent(Intent.ACTION_VIEW, Uri.parse(BOT)))
                }
                Problem.SUBSCRIBE -> Notice(stringResource(R.string.problem_subscribe), "@spoteezy") {
                    context.open(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/spoteezy")))
                }
            }
        }
        item { NowCard(live, settings.paused) }
        item { SwitchRow(R.string.pause, R.string.pause_sub, settings.paused, app::setPaused) }

        val (new, known) = rows.partition { rules.mode(it.pkg) == null }
        items(new, key = { it.pkg }) { row ->
            NewAppCard(row, Apps.choices(row.pkg, browsers)) { choose(row.pkg, it) }
        }
        item { Section(R.string.apps, R.string.apps_sub) }
        items(known, key = { it.pkg }) { row ->
            AppItem(row, rules.mode(row.pkg), Apps.choices(row.pkg, browsers)) { choose(row.pkg, it) }
        }
        item {
            OutlinedButton(onAdd, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.add_app)) }
        }

        item { Section(R.string.settings) }
        val vendor = Vendor.current
        if (vendor != null && !settings.sleepHintDone) {
            item {
                Notice(stringResource(vendor.hint), stringResource(R.string.open_settings), stringResource(R.string.done), {
                    app.store.settings.update { it.copy(sleepHintDone = true) }
                }) { vendor.openSettings(context) }
            }
        }
        item {
            SwitchRow(R.string.music_history, R.string.music_history_sub, settings.musicHistory) { on ->
                app.store.settings.update { it.copy(musicHistory = on) }
            }
        }
        item {
            SwitchRow(R.string.keep_alive, R.string.keep_alive_sub, settings.keepAlive) { on ->
                app.store.settings.update { it.copy(keepAlive = on) }
            }
        }
        if (!canNotify) item { SwitchRow(R.string.allow_notices, R.string.allow_notices_sub, false) { onAllowNotices() } }
        item {
            TextButton({ leaving = true }) { Text(stringResource(R.string.disconnect), color = MaterialTheme.colorScheme.error) }
        }
    }

    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text(stringResource(R.string.disconnect)) },
            text = { Text(stringResource(R.string.disconnect_text)) },
            confirmButton = {
                TextButton({
                    leaving = false
                    app.disconnect()
                }) { Text(stringResource(R.string.disconnect), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ leaving = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Section(title: Int, sub: Int? = null) = Column(Modifier.padding(top = 12.dp)) {
    Text(
        stringResource(title), Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
    )
    if (sub != null) Muted(stringResource(sub))
}

@Composable
private fun NowCard(live: Live, paused: Boolean) {
    val context = LocalContext.current
    val now = live.now
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Muted(stringResource(R.string.now))
        val title = when {
            paused -> stringResource(R.string.paused)
            now != null -> now.title
            else -> stringResource(R.string.nothing)
        }
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        when {
            paused -> Muted(stringResource(R.string.pause_sub))
            !live.connected -> Muted(stringResource(R.string.not_connected))
            now == null -> Muted(stringResource(R.string.nothing_sub))
            else -> {
                if (now.artist != now.videoSource) Muted(now.artist)
                Text(
                    stringResource(if (now.videoSource != null) R.string.video_in else R.string.music_in, remember(now.pkg) { context.appLabel(now.pkg) }),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary,
                )
            }
        }
    }
}

@Composable
private fun SwitchRow(title: Int, sub: Int, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(stringResource(title))
        Muted(stringResource(sub))
    }
    Switch(on, onCheckedChange = null)
}

@Composable
private fun AppItem(row: AppRow, mode: AppMode?, choices: List<AppMode>, onMode: (AppMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val icon = remember(row.pkg) { row.icon?.toBitmap(96, 96)?.asImageBitmap() }
        if (icon != null) Image(icon, null, Modifier.size(36.dp)) else Spacer(Modifier.size(36.dp))
        Text(row.label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Box {
            OutlinedButton({ open = true }) {
                Text(stringResource(modeName(mode)), color = if (mode == null) MaterialTheme.colorScheme.secondary else Color.Unspecified)
            }
            DropdownMenu(open, { open = false }) {
                choices.forEach {
                    DropdownMenuItem({ Text(stringResource(modeName(it))) }, {
                        open = false
                        onMode(it)
                    })
                }
            }
        }
    }
}

/** The same question as in the notification, for those who missed it or turned notifications off. */
@Composable
private fun NewAppCard(row: AppRow, choices: List<AppMode>, onMode: (AppMode) -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.secondaryContainer).padding(16.dp),
) {
    val color = MaterialTheme.colorScheme.onSecondaryContainer
    Text(stringResource(R.string.ask_title, row.label), color = color, fontWeight = FontWeight.SemiBold)
    if (AppMode.BROWSER in choices) {
        Text(stringResource(R.string.ask_browser_text), style = MaterialTheme.typography.bodyMedium, color = color)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        choices.forEach { TextButton({ onMode(it) }) { Text(stringResource(answerName(it)), color = color) } }
    }
}

fun answerName(mode: AppMode) = if (mode == AppMode.BROWSER) R.string.send else modeName(mode)

private fun modeName(mode: AppMode?) = when (mode) {
    AppMode.MUSIC -> R.string.mode_music
    AppMode.VIDEO -> R.string.mode_video
    AppMode.BROWSER -> R.string.mode_browser
    AppMode.OFF -> R.string.mode_off
    null -> R.string.mode_ask
}

@Composable
fun AddAppScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val settings by app.store.settings.flow.collectAsStateWithLifecycle()
    val browsers by app.browsers.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val rows = appRows(null).orEmpty().filter { it.pkg != context.packageName && it.pkg !in Apps.unsupported && it.label.contains(query.trim(), ignoreCase = true) }
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = pagePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { TextButton(onBack, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.back)) } }
        item { Title(stringResource(R.string.add_app)) }
        item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.search)) }, singleLine = true)
        }
        items(rows, key = { it.pkg }) { row ->
            AppItem(row, settings.rules(browsers).mode(row.pkg), Apps.choices(row.pkg, browsers)) { app.setMode(row.pkg, it) }
        }
    }
}
