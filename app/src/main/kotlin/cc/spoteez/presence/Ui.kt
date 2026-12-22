package cc.spoteez.presence

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val light = lightColorScheme(
    primary = Color(0xFF1C1C1B), onPrimary = Color.White,
    secondary = Color(0xFF047F36), secondaryContainer = Color(0xFFE5F6EB), onSecondaryContainer = Color(0xFF04592A),
    background = Color(0xFFFBFBFA), onBackground = Color(0xFF1C1C1B),
    surface = Color(0xFFFBFBFA), onSurface = Color(0xFF1C1C1B), onSurfaceVariant = Color(0xFF6A6966),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFF3F2EF),
    outline = Color(0xFF858480), outlineVariant = Color(0xFFEAE9E5),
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

private val type = Typography().run {
    copy(bodyLarge = bodyLarge.copy(letterSpacing = 0.sp), bodyMedium = bodyMedium.copy(letterSpacing = 0.sp))
}

@Composable
fun PresenceTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light, typography = type) {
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
private const val CHANNEL = "https://t.me/spoteezy"
private val card = RoundedCornerShape(12.dp)
private val wide = Modifier.fillMaxWidth().heightIn(min = 48.dp)
private const val FIRST_APPS = 5

/** Some phones open the app's own page, the others only the list. */
private fun Context.openUsageAccess() {
    val own = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.fromParts("package", packageName, null))
    if (!open(own)) open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
}

private fun Context.web(url: String) = open(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

/** Phones get the full width, tablets a readable column in the middle. */
@Composable
private fun Centered(title: String, content: @Composable (Modifier) -> Unit) =
    Box(Modifier.fillMaxSize().semantics { paneTitle = title }, contentAlignment = Alignment.TopCenter) {
        content(Modifier.widthIn(max = 600.dp).fillMaxWidth().fillMaxHeight())
    }

@Composable
private fun Page(title: String, content: @Composable () -> Unit) = Centered(title) {
    Column(
        it.imePadding().verticalScroll(rememberScrollState()).padding(pagePadding()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) { content() }
}

/** Lists scroll under the system bars instead of being cut off by them. */
@Composable
private fun pagePadding(): PaddingValues {
    val bars = WindowInsets.safeDrawing.asPaddingValues()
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
private fun Lines(texts: List<String>, numbered: Boolean = false) = Column {
    texts.forEachIndexed { i, text ->
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (numbered) Text("${i + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text)
        }
    }
}

private class Choice(val label: Int, val onClick: () -> Unit)

@Composable
private fun Notice(text: String, vararg choices: Choice) = Column(
    Modifier.fillMaxWidth().clip(card).background(MaterialTheme.colorScheme.tertiaryContainer)
        .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = if (choices.isEmpty()) 14.dp else 4.dp),
) {
    val color = MaterialTheme.colorScheme.onTertiaryContainer
    Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = color)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        choices.forEach {
            TextButton(it.onClick, contentPadding = PaddingValues(0.dp)) {
                Text(stringResource(it.label), color = color, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private fun Context.clipboardText(): String =
    getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()

@Composable
fun ConnectScreen(replacing: Boolean = false, onDone: () -> Unit = {}) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }
    var pairingStartedHere by rememberSaveable { mutableStateOf(false) }

    fun connect(text: String) {
        if (busy) return
        error = null
        // People paste the bot's whole message.
        val value = Regex("stu_[A-Za-z0-9_-]+").find(text)?.value
        if (value == null) {
            error = if (text.isBlank()) R.string.error_empty else R.string.error_not_token
            return
        }
        busy = true
        scope.launch {
            val (reply, me) = app.sender.check(value)
            busy = false
            when {
                me != null -> {
                    app.connect(value, me.userId, me.firstName ?: me.username)
                    onDone()
                }
                reply.code == 401 -> error = R.string.error_token
                reply.code == 0 -> error = R.string.error_network
                else -> error = R.string.error_server
            }
        }
    }

    val pairing by app.pairing.state.collectAsStateWithLifecycle()
    val waiting = pairing as? PairState.Waiting
    // Once per code: a turned screen must not throw the person back into Telegram.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(waiting?.code) {
        if (waiting != null && opened != waiting.code) {
            val first = pairingStartedHere
            opened = waiting.code
            if (first) context.web(waiting.url)
        }
    }
    if (waiting != null) {
        WaitingScreen(waiting)
        return
    }

    val title = stringResource(if (replacing) R.string.replace_title else R.string.connect_title)
    Page(title) {
        Brand()
        Title(title)
        if (!replacing) Muted(stringResource(R.string.connect_text))
        Lines(listOf(R.string.connect_step1, R.string.connect_step2, R.string.connect_step3).map { stringResource(it) }, numbered = true)
        val starting = pairing == PairState.Starting
        Button(
            {
                error = null
                pairingStartedHere = true
                app.pairing.start(context.deviceName(), BuildConfig.VERSION_NAME)
            },
            wide, enabled = !starting && !busy,
        ) { Text(stringResource(if (starting || busy) R.string.connecting else R.string.connect)) }
        val problem = error ?: (pairing as? PairState.Failed)?.let {
            when (it.why) {
                PairState.Why.NETWORK -> R.string.error_network
                PairState.Why.SERVER -> R.string.error_server
                PairState.Why.NOT_READY -> R.string.error_not_ready
                PairState.Why.TOO_OFTEN -> R.string.error_too_often
                PairState.Why.REJECTED -> R.string.error_rejected
                PairState.Why.EXPIRED -> R.string.error_expired
            }
        }
        problem?.let {
            Text(
                stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
            )
        }

        var byToken by rememberSaveable { mutableStateOf(false) }
        val showToken = byToken || (pairing as? PairState.Failed)?.why == PairState.Why.NOT_READY
        if (showToken) {
            Muted(stringResource(R.string.connect_reuse))
            OutlinedButton({ context.web("$BOT?start=token") }, wide, border = edge()) { Text(stringResource(R.string.get_token)) }
            OutlinedButton({ connect(context.clipboardText()) }, wide, enabled = !busy, border = edge()) {
                Text(stringResource(R.string.paste_and_connect))
            }
        } else {
            TextButton({ byToken = true }, wide) { Text(stringResource(R.string.by_token)) }
        }
        if (replacing) TextButton(onDone, wide) { Text(stringResource(R.string.cancel)) }
    }
}

private fun Context.deviceName(): String =
    Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)?.takeIf(String::isNotBlank) ?: Build.MODEL

@Composable
private fun WaitingScreen(waiting: PairState.Waiting) {
    val context = LocalContext.current
    val title = stringResource(R.string.pairing_title)
    BackHandler { context.app.pairing.cancel() }
    Page(title) {
        Brand()
        Title(title)
        Muted(stringResource(R.string.pairing_text))
        Muted(
            stringResource(if (waiting.offline) R.string.pairing_offline else R.string.pairing_waiting),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        OutlinedButton({ context.web(waiting.url) }, wide, border = edge()) { Text(stringResource(R.string.pairing_reopen)) }
        TextButton({ context.app.pairing.cancel() }, wide) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
private fun edge() = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)

@Composable
fun AccessScreen(fromFile: Boolean, tried: Boolean, onOpen: () -> Unit, onAppInfo: () -> Unit) {
    val title = stringResource(R.string.access_title)
    Page(title) {
        Brand()
        Title(title)
        Muted(stringResource(R.string.access_text))
        Lines(listOf(R.string.access_reads, R.string.access_browser).map { stringResource(it) })
        if (fromFile || (tried && Build.VERSION.SDK_INT >= 33)) {
            Text(stringResource(if (fromFile) R.string.file_title else R.string.restricted_title), fontWeight = FontWeight.SemiBold)
            Lines(listOf(R.string.file_step1, R.string.file_step2, R.string.file_step3, R.string.file_step4).map { stringResource(it) }, numbered = true)
            Button(onOpen, wide) { Text(stringResource(R.string.open_settings)) }
            OutlinedButton(onAppInfo, wide, border = edge()) { Text(stringResource(R.string.open_app_info)) }
        } else {
            Button(onOpen, wide) { Text(stringResource(R.string.open_settings)) }
        }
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
fun HomeScreen(
    canNotify: Boolean, onAllowNotices: () -> Unit, onNoticeSettings: () -> Unit, onListenerSettings: () -> Unit,
    onReplaceToken: () -> Unit, onAdd: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.app
    val settings by app.store.settings.flow.collectAsStateWithLifecycle()
    val live by app.live.collectAsStateWithLifecycle()
    val problems by app.sender.problem.collectAsStateWithLifecycle()
    val browsers by app.browsers.collectAsStateWithLifecycle()
    val game by app.games.game.collectAsStateWithLifecycle()
    val lastGame by app.games.lastShown.collectAsStateWithLifecycle()
    val gamesRefused by app.games.needsSubscription.collectAsStateWithLifecycle()
    var usage by remember { mutableStateOf(GameWatcher.allowed(context)) }
    LifecycleResumeEffect(Unit) {
        usage = GameWatcher.allowed(context)
        app.games.poke()
        onPauseOrDispose { }
    }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(Unit) {
        scope.launch { app.checkUpdate(Updates.ON_OPEN_MS) }
        onPauseOrDispose { }
    }
    val update = settings.update?.takeIf { settings.checkUpdates && Updates.newer(it.version, BuildConfig.VERSION_NAME) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    var all by rememberSaveable { mutableStateOf(false) }
    val rules = settings.rules(browsers)
    val shown = remember(settings.seen, settings.modes) { Apps.known - Apps.browsers + settings.seen + settings.modes.keys }
    val rows = appRows(shown).orEmpty()

    fun choose(pkg: String, mode: AppMode) {
        app.setMode(pkg, mode)
        Notices.cancelAsk(context, pkg)
    }

    Centered(stringResource(R.string.app_name)) { column ->
        LazyColumn(column, contentPadding = pagePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Brand() }
            items(problems.sorted()) { p ->
                when (p) {
                    Problem.OFFLINE -> Notice(stringResource(R.string.problem_offline))
                    Problem.SERVER -> Notice(stringResource(R.string.problem_server))
                    Problem.BAD_TOKEN -> Notice(stringResource(R.string.problem_token), Choice(R.string.replace_token, onReplaceToken))
                    Problem.LASTFM -> Notice(stringResource(R.string.problem_lastfm), Choice(R.string.lastfm_sign_in) { context.web("$BOT?start=lastfm") })
                    Problem.SUBSCRIBE -> Notice(stringResource(R.string.problem_subscribe), Choice(R.string.open_channel) { context.web(CHANNEL) })
                }
            }
            if (update != null) {
                item { Notice(stringResource(R.string.update_title, update.version), Choice(R.string.update_download) { context.web(update.url) }) }
            }
            item { NowCard(live, game, lastGame.takeIf { settings.games }, settings.paused, problems, app::setPaused, onListenerSettings) }
            if (settings.games && !usage) {
                item { Notice(stringResource(R.string.games_access), Choice(R.string.open_settings) { context.openUsageAccess() }) }
            }
            if (settings.games && gamesRefused) {
                item { Notice(stringResource(R.string.games_subscribe), Choice(R.string.open_channel) { context.web(CHANNEL) }) }
            }

            val (new, known) = rows.partition { rules.mode(it.pkg) == null }
            items(new, key = { it.pkg }) { row ->
                NewAppCard(row, Apps.choices(row.pkg, browsers)) { choose(row.pkg, it) }
            }
            if (settings.askLastfm && settings.lastfm?.connected == true) {
                item {
                    Notice(
                        stringResource(R.string.lastfm_again),
                        Choice(R.string.lastfm_app) { scope.launch { app.setLastfm(true) } },
                        Choice(R.string.lastfm_no) { app.declineLastfm() },
                    )
                }
            }
            if (!canNotify && !settings.askedForNotices) {
                item {
                    fun answered() = app.store.settings.update { it.copy(askedForNotices = true) }
                    Notice(
                        stringResource(R.string.notices_text),
                        Choice(R.string.allow) {
                            answered()
                            onAllowNotices()
                        },
                        Choice(R.string.not_now) { answered() },
                    )
                }
            }
            val vendor = Vendor.current
            if (vendor != null && !settings.sleepHintDone && settings.seen.isNotEmpty()) {
                item {
                    Notice(
                        stringResource(vendor.hint),
                        Choice(R.string.open_settings) { vendor.openSettings(context) },
                        Choice(R.string.done) { app.store.settings.update { it.copy(sleepHintDone = true) } },
                    )
                }
            }

            item { Section(R.string.apps, R.string.apps_sub) }
            val ordered = known.sortedBy { rules.mode(it.pkg) == AppMode.OFF }
            items(if (all) ordered else ordered.take(FIRST_APPS), key = { it.pkg }) { row ->
                AppItem(
                    row, rules.mode(row.pkg), Apps.choices(row.pkg, browsers),
                    onReset = if (row.pkg in settings.modes) ({ app.forget(row.pkg) }) else null,
                    lastfm = rules.toLastfm(row.pkg).takeIf { rules.lastfm && rules.mode(row.pkg) in setOf(AppMode.MUSIC, AppMode.BROWSER) },
                    onLastfm = { app.setLastfmFor(row.pkg, it) },
                ) { choose(row.pkg, it) }
            }
            if (!all && ordered.size > FIRST_APPS) {
                item { TextButton({ all = true }, wide) { Text(stringResource(R.string.show_all, ordered.size)) } }
            }
            item { OutlinedButton(onAdd, wide, border = edge()) { Text(stringResource(R.string.add_app)) } }

            item { Section(R.string.settings) }
            item {
                if (settings.token?.startsWith(DEVICE_TOKEN) == true) {
                    SwitchRow(R.string.games, R.string.games_sub, settings.games) { on ->
                        app.store.settings.update { it.copy(games = on) }
                        KeepAlive.sync(context)
                        if (on && !usage) context.openUsageAccess()
                    }
                } else {
                    ActionRow(stringResource(R.string.games), stringResource(R.string.games_needs_pairing), onReplaceToken)
                }
            }
            settings.lastfm?.let { lastfm ->
                item { LastfmRow(lastfm, onSignIn = { context.web("$BOT?start=lastfm") }) }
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
            if (BuildConfig.UPDATE_URL.isNotEmpty()) {
                item {
                    SwitchRow(R.string.updates, R.string.updates_sub, settings.checkUpdates) { on ->
                        app.store.settings.update { it.copy(checkUpdates = on) }
                        if (on) scope.launch { app.checkUpdate(0) }
                    }
                }
            }
            item { Muted(stringResource(R.string.version, BuildConfig.VERSION_NAME)) }
            if (!canNotify && settings.askedForNotices) {
                item { ActionRow(stringResource(R.string.notices_off), stringResource(R.string.notices_off_sub), onNoticeSettings) }
            }
            item { ActionRow(stringResource(R.string.disconnect), settings.userName?.let { stringResource(R.string.account, it) }, { leaving = true }, MaterialTheme.colorScheme.error) }
        }
    }

    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text(stringResource(R.string.disconnect_title)) },
            text = { Text(stringResource(R.string.disconnect_text)) },
            confirmButton = {
                TextButton({
                    leaving = false
                    app.disconnect()
                }) { Text(stringResource(R.string.disconnect_yes), color = MaterialTheme.colorScheme.error) }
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
private fun NowCard(live: Live, game: Game?, lastGame: String?, paused: Boolean, problems: Set<Problem>, onPause: (Boolean) -> Unit, onListenerSettings: () -> Unit) {
    val context = LocalContext.current
    val now = live.now
    val silent = live.silent
    val stopped = Problem.BAD_TOKEN in problems
    val delayed = Problem.OFFLINE in problems || Problem.SERVER in problems
    fun label(pkg: String) = context.appLabel(pkg)
    val (title, sub) = when {
        stopped -> stringResource(R.string.stopped) to null
        paused -> stringResource(R.string.paused) to stringResource(R.string.paused_sub)
        !live.connected -> stringResource(R.string.connecting_android) to stringResource(R.string.not_connected)
        now != null -> now.title to now.artist.takeIf { it != now.videoSource }
        game != null -> game.name to stringResource(R.string.playing_game)
        silent == null -> stringResource(R.string.nothing) to
            (lastGame?.let { stringResource(R.string.last_game, it) } ?: stringResource(R.string.nothing_sub))
        else -> stringResource(R.string.not_sending) to when (silent.why) {
            Silent.Why.NOT_CHOSEN -> stringResource(R.string.why_not_chosen, label(silent.pkg))
            Silent.Why.OFF -> stringResource(R.string.why_off, label(silent.pkg))
            Silent.Why.SITE -> stringResource(R.string.why_site, label(silent.pkg))
            Silent.Why.CAST -> stringResource(R.string.why_cast, label(silent.pkg))
        }
    }
    val sending = now != null && !stopped && !paused && live.connected
    Column(
        Modifier.fillMaxWidth().clip(card).background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, card).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (sub != null) Muted(sub)
        if (game != null && now != null && !stopped && !paused) Muted(stringResource(R.string.playing_game_also, game.name))
        if (sending) {
            Text(
                stringResource(if (now.videoSource != null) R.string.video_in else R.string.music_in, label(now.pkg)) +
                    if (delayed) " · " + stringResource(R.string.waiting_net_short) else "",
                style = MaterialTheme.typography.labelLarge,
                color = if (delayed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.secondary,
            )
            Muted(stringResource(R.string.who_sees), Modifier.padding(top = 4.dp))
        }
        Row(Modifier.padding(top = 8.dp)) {
            when {
                stopped -> Unit
                !live.connected && !paused -> OutlinedButton(onListenerSettings, border = edge()) { Text(stringResource(R.string.open_settings)) }
                paused -> Button({ onPause(false) }) { Text(stringResource(R.string.resume)) }
                else -> OutlinedButton({ onPause(true) }, border = edge()) { Text(stringResource(R.string.pause)) }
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
    Switch(on, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.secondary))
}

@Composable
private fun LastfmRow(lastfm: PhoneLastfm, onSignIn: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<Int?>(null) }
    val pano = remember { runCatching { context.packageManager.getApplicationInfo("com.arn.scrobble", 0) }.isSuccess }
    if (!lastfm.connected) {
        ActionRow(stringResource(R.string.lastfm), stringResource(R.string.lastfm_not_linked), onSignIn)
        return
    }
    Column {
        SwitchRow(R.string.lastfm, R.string.lastfm_sub, lastfm.enabled) { on -> scope.launch { error = app.setLastfm(on) } }
        if (lastfm.enabled && pano) Notice(stringResource(R.string.lastfm_pano))
        error?.let {
            Text(
                stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun ActionRow(title: String, sub: String?, onClick: () -> Unit, color: Color = Color.Unspecified) = Column(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
    verticalArrangement = Arrangement.Center,
) {
    Text(title, color = color)
    if (sub != null) Muted(sub)
}

@Composable
private fun AppItem(
    row: AppRow, mode: AppMode?, choices: List<AppMode>, onReset: (() -> Unit)? = null,
    lastfm: Boolean? = null, onLastfm: (Boolean) -> Unit = {}, onMode: (AppMode) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .clickable(onClickLabel = stringResource(R.string.change), role = Role.DropdownList) { open = true },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val icon = remember(row.pkg) { row.icon?.toBitmap(96, 96)?.asImageBitmap() }
            if (icon != null) Image(icon, null, Modifier.size(36.dp)) else Spacer(Modifier.size(36.dp))
            Column(Modifier.weight(1f)) {
                Text(row.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Muted(stringResource(modeName(mode)) + if (lastfm == true) " · Last.fm" else "")
            }
            Icon(painterResource(R.drawable.ic_expand), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(open, { open = false }) {
            choices.forEach {
                DropdownMenuItem(
                    { Text(stringResource(modeName(it))) },
                    {
                        open = false
                        onMode(it)
                    },
                    Modifier.semantics { selected = it == mode },
                    leadingIcon = { RadioButton(it == mode, onClick = null) },
                )
            }
            if (lastfm != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DropdownMenuItem(
                    { Text(stringResource(R.string.lastfm_app)) },
                    {
                        open = false
                        onLastfm(!lastfm)
                    },
                    Modifier.semantics { toggleableState = if (lastfm) ToggleableState.On else ToggleableState.Off },
                    leadingIcon = { Checkbox(lastfm, onCheckedChange = null) },
                )
            }
            if (onReset != null) {
                DropdownMenuItem({ Text(stringResource(R.string.reset)) }, {
                    open = false
                    onReset()
                })
            }
        }
    }
}

/** The same question as in the notification, for those who missed it or turned notifications off. */
@Composable
private fun NewAppCard(row: AppRow, choices: List<AppMode>, onMode: (AppMode) -> Unit) = Column(
    Modifier.fillMaxWidth().clip(card).background(MaterialTheme.colorScheme.secondaryContainer).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    val color = MaterialTheme.colorScheme.onSecondaryContainer
    Text(stringResource(R.string.ask_title, row.label), color = color, fontWeight = FontWeight.SemiBold)
    Text(
        stringResource(if (AppMode.BROWSER in choices) R.string.ask_browser_text else R.string.ask_text),
        style = MaterialTheme.typography.bodyMedium, color = color,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach {
            OutlinedButton({ onMode(it) }, border = BorderStroke(1.dp, color)) { Text(stringResource(answerName(it)), color = color) }
        }
    }
}

fun answerName(mode: AppMode) = when (mode) {
    AppMode.MUSIC -> R.string.as_music
    AppMode.VIDEO -> R.string.as_video
    AppMode.BROWSER -> R.string.send
    AppMode.OFF -> R.string.mode_off
}

private fun modeName(mode: AppMode?) = when (mode) {
    AppMode.MUSIC -> R.string.mode_music
    AppMode.VIDEO -> R.string.mode_video
    AppMode.BROWSER -> R.string.mode_browser
    AppMode.OFF -> R.string.mode_off
    null -> R.string.mode_none
}

@Composable
fun AddAppScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val settings by app.store.settings.flow.collectAsStateWithLifecycle()
    val browsers by app.browsers.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val rows = appRows(null)
    val found = rows?.filter { it.pkg != context.packageName && it.label.contains(query.trim(), ignoreCase = true) }
    val title = stringResource(R.string.add_app)
    Centered(title) { column ->
        LazyColumn(column.imePadding(), contentPadding = pagePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                IconButton(onBack, Modifier.offset(x = (-12).dp)) {
                    Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back))
                }
            }
            item { Title(title) }
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.search)) }, singleLine = true)
            }
            if (found == null) item { Muted(stringResource(R.string.loading_apps)) }
            if (found?.isEmpty() == true) item { Muted(stringResource(R.string.nothing_found)) }
            items(found.orEmpty(), key = { it.pkg }) { row ->
                if (row.pkg in Apps.unsupported) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        Text(row.label)
                        Muted(stringResource(R.string.unsupported))
                    }
                } else {
                    AppItem(row, settings.rules(browsers).mode(row.pkg), Apps.choices(row.pkg, browsers)) { app.setMode(row.pkg, it) }
                }
            }
        }
    }
}
