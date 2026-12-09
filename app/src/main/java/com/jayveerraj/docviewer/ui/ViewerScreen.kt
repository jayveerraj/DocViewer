package com.jayveerraj.docviewer.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.jayveerraj.docviewer.DocKind
import com.jayveerraj.docviewer.OpenDoc
import com.jayveerraj.docviewer.R
import com.jayveerraj.docviewer.ReaderSettings
import com.jayveerraj.docviewer.ReaderTheme
import com.jayveerraj.docviewer.viewerCss
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ViewerScreen(
    document: OpenDoc,
    settings: ReaderSettings,
    onSettingsChange: (ReaderSettings) -> Unit,
    onPositionChange: (page: Int, fraction: Float) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var location by remember { mutableStateOf(DocLocation(document.startPage, document.startFraction)) }
    var percent by remember { mutableIntStateOf((document.startFraction * 100).roundToInt()) }
    var barsVisible by remember { mutableStateOf(true) }
    var menuOpen by remember { mutableStateOf(false) }
    val slides = document.content.slides
    val isPresentation = document.content.kind == DocKind.Presentation && slides > 0
    var slide by remember { mutableIntStateOf((document.startFraction * slides).toInt().coerceIn(0, maxOf(slides - 1, 0)) + 1) }
    var goToOpen by remember { mutableStateOf(false) }
    HideSystemBars(hidden = !barsVisible)

    val insets = WindowInsets.systemBarsIgnoringVisibility.asPaddingValues()
    val topPadding = (insets.calculateTopPadding() + 72.dp).value.roundToInt()
    val bottomPadding = (insets.calculateBottomPadding() + 80.dp).value.roundToInt()
    val kind = document.content.kind
    val css = remember(settings, kind, topPadding, bottomPadding) { viewerCss(settings, kind, topPadding, bottomPadding) }
    val background = Color(settings.theme.background)

    Box(Modifier.fillMaxSize().background(background)) {
        AndroidView(
            factory = { context -> DocView(context, document.file, document.content) },
            update = { view ->
                view.onTap = { barsVisible = !barsVisible }
                view.onPosition = { page, position ->
                    percent = (position * 100).roundToInt()
                    onPositionChange(page, position)
                }
                view.onCenter = { center -> if (isPresentation) slide = (center * slides).toInt().coerceIn(0, slides - 1) + 1 }
                view.setStyle(css, settings.textZoom, background.toArgb())
                view.show(location)
            },
            onRelease = { it.destroy() },
            modifier = Modifier.fillMaxSize(),
        )

        AnimatedVisibility(visible = barsVisible, enter = fadeIn(), exit = fadeOut()) {
            TopAppBar(
                title = { Text(document.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.more))
                    }
                    SettingsMenu(
                        expanded = menuOpen,
                        settings = settings,
                        onSettingsChange = onSettingsChange,
                        onDismiss = { menuOpen = false },
                        onGoToSlide = if (isPresentation) ({ goToOpen = true }) else null,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                ),
            )
        }

        if (kind == DocKind.Spreadsheet) {
            // The sheet tabs also show which sheet is open.
            AnimatedVisibility(
                visible = barsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)) {
                    ScrollableTabRow(
                        selectedTabIndex = location.page,
                        edgePadding = 8.dp,
                        containerColor = Color.Transparent,
                        modifier = Modifier.padding(bottom = insets.calculateBottomPadding()),
                    ) {
                        document.content.pages.forEachIndexed { index, page ->
                            Tab(
                                selected = index == location.page,
                                onClick = { if (index != location.page) location = DocLocation(index, 0f) },
                                text = { Text(page.name.ifBlank { stringResource(R.string.sheet_n, index + 1) }, maxLines = 1) },
                            )
                        }
                    }
                }
            }
        } else {
            AnimatedVisibility(
                visible = barsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = insets.calculateBottomPadding() + 16.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f),
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                ) {
                    Text(
                        if (isPresentation) stringResource(R.string.slide_counter, slide, slides) else stringResource(R.string.percent, percent),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier
                            .clickable(enabled = isPresentation) { goToOpen = true }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }

    if (goToOpen) {
        GoToSlideDialog(
            current = slide,
            total = slides,
            onGo = { number ->
                goToOpen = false
                location = DocLocation(0, 0f, "s$number")
            },
            onDismiss = { goToOpen = false },
        )
    }
}

@Composable
private fun GoToSlideDialog(current: Int, total: Int, onGo: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(current.toString()) }
    val number = text.trim().toIntOrNull()?.takeIf { it in 1..total }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.go_to_slide)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { value -> text = value.filter { it.isDigit() }.take(6) },
                label = { Text(stringResource(R.string.slide_range, total)) },
                singleLine = true,
                isError = number == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { number?.let(onGo) }),
            )
        },
        confirmButton = {
            TextButton(onClick = { number?.let(onGo) }, enabled = number != null) { Text(stringResource(R.string.go)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun SettingsMenu(
    expanded: Boolean,
    settings: ReaderSettings,
    onSettingsChange: (ReaderSettings) -> Unit,
    onDismiss: () -> Unit,
    onGoToSlide: (() -> Unit)?,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (onGoToSlide != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.go_to_slide)) },
                onClick = {
                    onDismiss()
                    onGoToSlide()
                },
            )
            HorizontalDivider()
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            TextButton(
                onClick = { onSettingsChange(settings.smaller()) },
                enabled = settings.textZoom > ReaderSettings.MIN_ZOOM,
            ) { Text("A−", contentDescriptionOf(R.string.smaller_text)) }
            Text(stringResource(R.string.percent, settings.textZoom), style = MaterialTheme.typography.labelLarge)
            TextButton(
                onClick = { onSettingsChange(settings.larger()) },
                enabled = settings.textZoom < ReaderSettings.MAX_ZOOM,
            ) { Text("A+", contentDescriptionOf(R.string.larger_text)) }
        }
        HorizontalDivider()
        Text(
            stringResource(R.string.theme),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        ReaderTheme.entries.forEach { theme ->
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            when (theme) {
                                ReaderTheme.Light -> R.string.theme_light
                                ReaderTheme.Paper -> R.string.theme_paper
                                ReaderTheme.Sepia -> R.string.theme_sepia
                                ReaderTheme.Dark -> R.string.theme_dark
                            },
                        ),
                    )
                },
                trailingIcon = { if (settings.theme == theme) Icon(Icons.Filled.Check, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onSettingsChange(settings.copy(theme = theme))
                },
            )
        }
    }
}

@Composable
private fun contentDescriptionOf(label: Int): Modifier {
    val description = stringResource(label)
    return Modifier.semantics { contentDescription = description }
}

/** Full-screen reading: hides the status and navigation bars; a swipe from the edge shows them for a moment. */
@Composable
private fun HideSystemBars(hidden: Boolean) {
    val view = LocalView.current
    DisposableEffect(hidden) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (controller != null) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (hidden) controller.hide(WindowInsetsCompat.Type.systemBars()) else controller.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
