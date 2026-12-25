package com.epubpro.feature.profile

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.epubProFilterChipColors
import com.epubpro.core.designsystem.components.epubProSliderColors
import com.epubpro.domain.model.ReaderSettings
import com.epubpro.domain.model.MAX_PAGE_TURN_SPEED_MS
import com.epubpro.domain.model.MIN_PAGE_TURN_SPEED_MS
import com.epubpro.domain.model.PAGE_TURN_SPEED_PRESETS_MS
import com.epubpro.domain.model.TapZoneAction
import com.epubpro.domain.model.TapZoneLayout

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageTurnControlScreen(
    onNavigateBack: () -> Unit,
    viewModel: ReadingDefaultsViewModel = hiltViewModel()
) {
    val settings by viewModel.settings.collectAsState()
    var showCustomTapZoneSheet by remember { mutableStateOf(false) }
    var draftPageTurnSpeedMs by remember(settings.pageTurnSpeedMs) { mutableIntStateOf(settings.pageTurnSpeedMs) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.reading_defaults_page_turn_control),
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Serif
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // ─── Info Banner ──────────────────────────────────
            item {
                InfoBannerCard()
            }

            // ─── Section Title: Chạm chuyển trang ─────────────
            item {
                Column(modifier = Modifier.padding(top = 4.dp)) {
                    Text(
                        text = stringResource(R.string.page_turn_section_tap),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(settings.tapZoneLayout.labelRes()),
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // ─── 3 Tap Zone Preset Cards ──────────────────────
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TapZonePresetCard(
                        layout = TapZoneLayout.HORIZONTAL,
                        isSelected = settings.tapZoneLayout == TapZoneLayout.HORIZONTAL,
                        onClick = { viewModel.setTapZoneLayout(TapZoneLayout.HORIZONTAL) },
                        modifier = Modifier.weight(1f)
                    )
                    TapZonePresetCard(
                        layout = TapZoneLayout.VERTICAL,
                        isSelected = settings.tapZoneLayout == TapZoneLayout.VERTICAL,
                        onClick = { viewModel.setTapZoneLayout(TapZoneLayout.VERTICAL) },
                        modifier = Modifier.weight(1f)
                    )
                    TapZonePresetCard(
                        layout = TapZoneLayout.BOTTOM_SPLIT,
                        isSelected = settings.tapZoneLayout == TapZoneLayout.BOTTOM_SPLIT,
                        onClick = { viewModel.setTapZoneLayout(TapZoneLayout.BOTTOM_SPLIT) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // ─── Custom Tap Zone Card ─────────────────────────
            item {
                CustomTapZoneCard(
                    onClick = { showCustomTapZoneSheet = true }
                )
            }

            item {
                Spacer(modifier = Modifier.height(6.dp))
            }

            // ─── Toggle Switches ──────────────────────────────
            item {
                PageTurnToggleRow(
                    icon = Icons.Default.FilterNone,
                    title = stringResource(R.string.page_turn_effect),
                    checked = settings.enablePageAnimation,
                    onCheckedChange = { viewModel.setPageAnimation(it) }
                )
            }

            item {
                PageTurnSpeedControl(
                    speedMs = draftPageTurnSpeedMs,
                    onSpeedChanged = { draftPageTurnSpeedMs = it },
                    onSpeedChangeFinished = { viewModel.setPageTurnSpeed(draftPageTurnSpeedMs) },
                    onPresetSelected = { speed ->
                        draftPageTurnSpeedMs = speed
                        viewModel.setPageTurnSpeed(speed)
                    }
                )
            }

            item {
                PageTurnToggleRow(
                    icon = Icons.Default.Keyboard,
                    title = stringResource(R.string.page_turn_keyboard),
                    subtitle = stringResource(R.string.page_turn_keyboard_desc),
                    checked = settings.enableKeyboardNavigation,
                    onCheckedChange = { viewModel.setKeyboardNavigation(it) }
                )
            }

            item {
                PageTurnToggleRow(
                    icon = Icons.Default.VolumeUp,
                    title = stringResource(R.string.page_turn_volume_keys),
                    checked = settings.enableVolumeKeyNavigation,
                    onCheckedChange = { viewModel.setVolumeKeyNavigation(it) }
                )
            }
        }
    }

    if (showCustomTapZoneSheet) {
        CustomTapZoneBottomSheet(
            currentActions = settings.tapZoneActions,
            onSave = viewModel::setTapZoneActions,
            onDismiss = { showCustomTapZoneSheet = false }
        )
    }
}

@Composable
private fun PageTurnSpeedControl(
    speedMs: Int,
    onSpeedChanged: (Int) -> Unit,
    onSpeedChangeFinished: () -> Unit,
    onPresetSelected: (Int) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.page_turn_speed_format, speedMs),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Slider(
            value = speedMs.toFloat(),
            onValueChange = { onSpeedChanged(it.toInt()) },
            onValueChangeFinished = onSpeedChangeFinished,
            valueRange = MIN_PAGE_TURN_SPEED_MS.toFloat()..MAX_PAGE_TURN_SPEED_MS.toFloat(),
            colors = epubProSliderColors()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PAGE_TURN_SPEED_PRESETS_MS.zip(
                listOf(R.string.page_turn_speed_fast, R.string.page_turn_speed_medium, R.string.page_turn_speed_slow)
            ).forEach { (speed, nameRes) ->
                FilterChip(
                    selected = speedMs == speed,
                    onClick = { onPresetSelected(speed) },
                    label = {
                        Text(
                            stringResource(R.string.page_turn_speed_option_format, stringResource(nameRes), speed),
                            fontSize = 11.sp
                        )
                    },
                    modifier = Modifier.weight(1f),
                    colors = epubProFilterChipColors()
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Info Banner
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun InfoBannerCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                text = stringResource(R.string.page_turn_autosave_hint),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onBackground,
                lineHeight = 18.sp
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Tap Zone Preset Card
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun TapZonePresetCard(
    layout: TapZoneLayout,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        label = "borderColor"
    )
    val bgColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceVariant,
        label = "bgColor"
    )

    Box(
        modifier = modifier
            .aspectRatio(0.72f)
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .border(
                width = if (isSelected) 2.dp else 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        // Diagram representation inside card
        TapZoneDiagram(
            layout = layout,
            isSelected = isSelected,
            modifier = Modifier.fillMaxSize()
        )

        // Selected checkmark indicator badge top-right
        if (isSelected) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(20.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

@Composable
private fun TapZoneDiagram(
    layout: TapZoneLayout,
    isSelected: Boolean,
    modifier: Modifier = Modifier
) {
    val lineColor = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline
    val iconColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant

    Box(modifier = modifier.padding(10.dp), contentAlignment = Alignment.Center) {
        // Dotted layout lines
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokeWidth = 2.dp.toPx()
            val dashPathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f)

            when (layout) {
                TapZoneLayout.HORIZONTAL -> {
                    // Two vertical dotted lines dividing into 3 columns
                    val colWidth = size.width / 3f
                    // Left line
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(colWidth, 0f),
                        end = androidx.compose.ui.geometry.Offset(colWidth, size.height),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                    // Right line
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(colWidth * 2, 0f),
                        end = androidx.compose.ui.geometry.Offset(colWidth * 2, size.height),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                    // Middle horizontal box dotted lines
                    val rowHeight = size.height / 3f
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(colWidth, rowHeight),
                        end = androidx.compose.ui.geometry.Offset(colWidth * 2, rowHeight),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(colWidth, rowHeight * 2),
                        end = androidx.compose.ui.geometry.Offset(colWidth * 2, rowHeight * 2),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                }
                TapZoneLayout.VERTICAL -> {
                    // Two horizontal dotted lines dividing into 3 rows
                    val rowHeight = size.height / 3f
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(0f, rowHeight),
                        end = androidx.compose.ui.geometry.Offset(size.width, rowHeight),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(0f, rowHeight * 2),
                        end = androidx.compose.ui.geometry.Offset(size.width, rowHeight * 2),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                    // Middle vertical box dotted lines
                    val colWidth = size.width / 3f
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(colWidth, rowHeight),
                        end = androidx.compose.ui.geometry.Offset(colWidth, rowHeight * 2),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(colWidth * 2, rowHeight),
                        end = androidx.compose.ui.geometry.Offset(colWidth * 2, rowHeight * 2),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                }
                TapZoneLayout.BOTTOM_SPLIT -> {
                    // Upper section & Lower section horizontal divider line
                    val rowHeight = size.height * 0.55f
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(0f, rowHeight),
                        end = androidx.compose.ui.geometry.Offset(size.width, rowHeight),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                    // Lower section vertical split line
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(size.width / 2f, rowHeight),
                        end = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                    // Middle box for menu in upper section
                    val colWidth = size.width / 3f
                    val topBoxHeight = rowHeight * 0.7f
                    val topBoxY = rowHeight * 0.15f
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(colWidth, topBoxY),
                        end = androidx.compose.ui.geometry.Offset(colWidth, topBoxY + topBoxHeight),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(colWidth * 2, topBoxY),
                        end = androidx.compose.ui.geometry.Offset(colWidth * 2, topBoxY + topBoxHeight),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(colWidth, topBoxY),
                        end = androidx.compose.ui.geometry.Offset(colWidth * 2, topBoxY),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                    drawLine(
                        color = lineColor,
                        start = androidx.compose.ui.geometry.Offset(colWidth, topBoxY + topBoxHeight),
                        end = androidx.compose.ui.geometry.Offset(colWidth * 2, topBoxY + topBoxHeight),
                        strokeWidth = strokeWidth,
                        pathEffect = dashPathEffect
                    )
                }
            }
        }

        // Icons overlaid on the diagram
        when (layout) {
            TapZoneLayout.HORIZONTAL -> {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = iconColor, modifier = Modifier.size(24.dp))
                    }
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Menu, contentDescription = null, tint = iconColor, modifier = Modifier.size(22.dp))
                    }
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = iconColor, modifier = Modifier.size(24.dp))
                    }
                }
            }
            TapZoneLayout.VERTICAL -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = null, tint = iconColor, modifier = Modifier.size(24.dp))
                    }
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Menu, contentDescription = null, tint = iconColor, modifier = Modifier.size(22.dp))
                    }
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = iconColor, modifier = Modifier.size(24.dp))
                    }
                }
            }
            TapZoneLayout.BOTTOM_SPLIT -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.weight(0.55f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Menu, contentDescription = null, tint = iconColor, modifier = Modifier.size(22.dp))
                    }
                    Row(modifier = Modifier.weight(0.45f).fillMaxWidth()) {
                        Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, tint = iconColor, modifier = Modifier.size(24.dp))
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = iconColor, modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Custom Tap Zone Card (Tùy chỉnh vùng chạm)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun CustomTapZoneCard(onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Mini 3x3 grid illustration container
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(4.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    verticalArrangement = Arrangement.SpaceEvenly,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize()
                ) {
                    repeat(3) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("←", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("👁", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("→", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.tap_zone_custom_title),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.tap_zone_custom_desc),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Page Turn Toggle Row
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun PageTurnToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onBackground
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Custom 9-Zone Tap Bottom Sheet / Dialog
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomTapZoneBottomSheet(
    currentActions: List<TapZoneAction>,
    onSave: (List<TapZoneAction>) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedZoneIndex by remember { mutableStateOf<Int?>(null) }
    val zoneActions = remember(currentActions) {
        mutableStateMapOf<Int, TapZoneAction>().apply {
            currentActions.forEachIndexed { index, action -> put(index, action) }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.tap_zone_custom_sheet_title),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Serif
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.tap_zone_custom_sheet_hint),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(20.dp))

            // 3x3 Grid Matrix
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .aspectRatio(0.7f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    repeat(3) { rowIndex ->
                        Row(modifier = Modifier.weight(1f)) {
                            repeat(3) { colIndex ->
                                val zoneIndex = rowIndex * 3 + colIndex
                                val action = zoneActions[zoneIndex] ?: TapZoneAction.TOGGLE_CONTROLS
                                val isSelected = selectedZoneIndex == zoneIndex

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                                        )
                                        .clickable { selectedZoneIndex = zoneIndex },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = getActionIconText(action),
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = stringResource(action.labelRes()),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Selected Zone Action Selector Dialog
            if (selectedZoneIndex != null) {
                Text(
                    text = stringResource(R.string.tap_zone_custom_zone_format, selectedZoneIndex!! + 1),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TapZoneAction.values().forEach { action ->
                        FilterChip(
                            selected = zoneActions[selectedZoneIndex] == action,
                            onClick = {
                                zoneActions[selectedZoneIndex!!] = action
                            },
                            label = { Text(stringResource(action.labelRes()), fontSize = 11.sp) },
                            modifier = Modifier.weight(1f),
                            colors = epubProFilterChipColors()
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = {
                    onSave(List(9) { index -> zoneActions[index] ?: TapZoneAction.TOGGLE_CONTROLS })
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(stringResource(R.string.tap_zone_custom_done), fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

/**
 * Ký hiệu ngắn vẽ trong ô của lưới 9 vùng chạm.
 *
 * @param action Hành động gán cho vùng.
 * @return Mũi tên cho lật trang, chữ "Menu" cho hiện/ẩn thanh công cụ.
 */
@Composable
private fun getActionIconText(action: TapZoneAction): String = when (action) {
    TapZoneAction.PREV_PAGE -> "←"
    TapZoneAction.NEXT_PAGE -> "→"
    TapZoneAction.TOGGLE_CONTROLS -> stringResource(R.string.tap_zone_action_menu_short)
}