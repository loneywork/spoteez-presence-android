package cc.spoteez.presence

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS
import android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
import android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PresenceTheme { Root() } }
    }
}

@Composable
private fun Root() {
    val context = LocalContext.current
    val app = context.app
    val settings by app.store.settings.flow.collectAsStateWithLifecycle()
    var access by rememberSaveable { mutableStateOf(MediaListener.hasAccess(context)) }
    var notices by rememberSaveable { mutableStateOf(canNotify(context)) }
    var resumes by rememberSaveable { mutableIntStateOf(0) }
    var askedForAccess by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var replacing by rememberSaveable { mutableStateOf(false) }

    LifecycleResumeEffect(Unit) {
        access = MediaListener.hasAccess(context)
        notices = canNotify(context)
        resumes++
        onPauseOrDispose { }
    }
    LaunchedEffect(resumes, settings.token) {
        app.findBrowsers()
        settings.token?.let { app.sender.check(it) }
    }
    LaunchedEffect(resumes, access, settings.token, settings.keepAlive) {
        KeepAlive.sync(context)
        Rebind.ifNeeded(context)
        app.sender.retry()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notices = granted
    }
    val ready = settings.token != null && access
    LaunchedEffect(ready) {
        if (ready && !settings.askedForNotices) {
            app.store.settings.update { it.copy(askedForNotices = true) }
            if (!notices && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    when {
        settings.token == null -> ConnectScreen()
        replacing -> {
            BackHandler { replacing = false }
            ConnectScreen(onDone = { replacing = false })
        }
        !access -> AccessScreen(
            showHelp = askedForAccess,
            onOpen = {
                askedForAccess = true
                context.openListenerSettings()
            },
            onAppInfo = { context.open(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) },
        )
        adding -> {
            BackHandler { adding = false }
            AddAppScreen(onBack = { adding = false })
        }
        else -> HomeScreen(
            canNotify = notices,
            onAllowNotices = {
                context.open(
                    Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            },
            onReplaceToken = { replacing = true },
            onAdd = { adding = true },
        )
    }
}

private fun canNotify(context: Context) = Notices.allowed(context)

fun Context.open(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    // Some vendors keep their settings screens to themselves.
    false
}

private fun Context.openListenerSettings() {
    val direct = Build.VERSION.SDK_INT >= 30 && open(
        Intent(ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, MediaListener.component(this).flattenToString()),
    )
    if (!direct) open(Intent(ACTION_NOTIFICATION_LISTENER_SETTINGS))
}
