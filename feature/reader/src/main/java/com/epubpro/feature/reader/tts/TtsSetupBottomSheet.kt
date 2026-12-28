package com.epubpro.feature.reader.tts

import androidx.compose.ui.semantics.Role
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.VoicePreview
import com.epubpro.core.designsystem.components.VoicePreviewIconButton
import com.epubpro.core.designsystem.components.VoicePreviewStatus
import com.epubpro.core.designsystem.components.VoicePreviewTextButton
import com.epubpro.core.designsystem.components.epubProFilterChipColors
import com.epubpro.core.designsystem.components.epubProSliderColors
import com.epubpro.core.designsystem.components.statusOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.epubpro.domain.model.AiTtsBackend
import com.epubpro.domain.model.ReadingRhythm
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.model.TtsVoice
import com.epubpro.domain.model.VieNeuQualityPreset

/**
 * Bảng chọn giọng đọc trước khi nghe, cho cả máy hoặc riêng sách đang mở.
 *
 * @param currentSettings Cài đặt đang dùng để đọc sách này.
 * @param scope Sách đang dùng giọng riêng hay cài đặt chung.
 * @param onGetAvailableVoices Lấy các giọng của một loại giọng và ngôn ngữ, gọi ngoài main thread.
 * @param onDismiss Đóng bảng mà không lưu.
 * @param onPreviewVoice Đọc thử bằng cài đặt đang chọn, không lưu.
 * @param onPreviewRhythm Đọc thử đoạn truyện mẫu bằng cài đặt và nhịp đọc đang chọn, không lưu.
 * @param onPreviewLine Đọc thử một câu thoại bằng cài đặt cho trước; báo khi có tiếng và khi kết thúc vì bất cứ lý do gì.
 * @param onStopPreview Dừng đọc thử; cũng được gọi khi đóng bảng hoặc rời app.
 * @param onStartListening Lưu cài đặt rồi nghe; `isBookOnly` là chỉ lưu cho sách đang mở.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TtsSetupBottomSheet(
    currentSettings: TtsSettings,
    scope: BookVoiceScope,
    onGetAvailableVoices: (isAiVoice: Boolean, language: String) -> List<TtsVoice>,
    onDismiss: () -> Unit,
    onPreviewVoice: (settings: TtsSettings) -> Unit,
    onPreviewRhythm: (settings: TtsSettings) -> Unit,
    onPreviewLine: (line: String, settings: TtsSettings, onStarted: () -> Unit, onFinished: () -> Unit) -> Unit,
    onStopPreview: () -> Unit,
    onStartListening: (newSettings: TtsSettings, isBookOnly: Boolean) -> Unit
) {
    // Phần không có trên bảng (số bước, số luồng…) giữ theo cài đặt làm gốc này.
    var baseSettings by remember { mutableStateOf(currentSettings) }
    var isBookOnly by remember { mutableStateOf(scope.hasOwnVoice) }
    var dialogueVoiceId by remember { mutableStateOf(currentSettings.dialogueVoiceId) }
    var femaleDialogueVoiceId by remember { mutableStateOf(currentSettings.femaleDialogueVoiceId) }
    var readsWithEmotion by remember { mutableStateOf(currentSettings.readsWithEmotion) }
    var rhythm by remember { mutableStateOf(currentSettings.rhythm) }
    var isAiVoice by remember { mutableStateOf(currentSettings.isAiVoice) }
    var speed by remember { mutableStateOf(currentSettings.speed) }
    var pitch by remember { mutableStateOf(if (currentSettings.isAiVoice) 1.0f else currentSettings.pitch) }
    var language by remember { mutableStateOf(if (currentSettings.isAiVoice) "vi" else currentSettings.language) }
    var selectedVoiceId by remember { mutableStateOf(currentSettings.voiceId) }
    var vieNeuPreset by remember { mutableStateOf(currentSettings.vieNeuPreset) }
    var selectedBackend by remember { mutableStateOf(currentSettings.selectedAiBackend()) }
    var showLanguageMenu by remember { mutableStateOf(false) }
    var showVoiceMenu by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<VoicePreview?>(null) }

    val currentOnStopPreview by rememberUpdatedState(onStopPreview)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) currentOnStopPreview()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            currentOnStopPreview()
        }
    }

    val applySettings: (TtsSettings) -> Unit = { settings ->
        baseSettings = settings
        isAiVoice = settings.isAiVoice
        speed = settings.speed
        pitch = settings.pitch
        language = settings.language
        selectedVoiceId = settings.voiceId
        vieNeuPreset = settings.vieNeuPreset
        selectedBackend = settings.selectedAiBackend()
        dialogueVoiceId = settings.dialogueVoiceId
        femaleDialogueVoiceId = settings.femaleDialogueVoiceId
        readsWithEmotion = settings.readsWithEmotion
        rhythm = settings.rhythm
    }

    val currentOnGetAvailableVoices by rememberUpdatedState(onGetAvailableVoices)
    val availableVoices by produceState(
        initialValue = emptyList<TtsVoice>(),
        key1 = isAiVoice,
        key2 = language
    ) {
        value = withContext(Dispatchers.IO) {
            currentOnGetAvailableVoices(isAiVoice, language)
        }
    }
    val hasVieNeuVoices = availableVoices.any { it.aiBackend == AiTtsBackend.VIENEU_NANO }
    val hasTurboVoices = availableVoices.any { it.aiBackend == AiTtsBackend.VIENEU_TURBO }
    val hasSherpaVoices = availableVoices.any {
        it.aiBackend == AiTtsBackend.SHERPA_VITS || it.aiBackend == null
    }

    LaunchedEffect(isAiVoice, language, availableVoices) {
        if (isAiVoice && language != "vi") language = "vi"
        if (isAiVoice && availableVoices.isNotEmpty()) {
            if (selectedVoiceId != null && availableVoices.none { it.id == selectedVoiceId }) {
                selectedVoiceId = null
            }
            val matchedVoice = availableVoices.firstOrNull { it.id == selectedVoiceId }
            if (matchedVoice != null) {
                selectedBackend = when {
                    matchedVoice.aiBackend == AiTtsBackend.VIENEU_TURBO ||
                        TtsSettings.isVieNeuTurboVoiceId(matchedVoice.id) -> AiTtsBackend.VIENEU_TURBO
                    matchedVoice.aiBackend == AiTtsBackend.VIENEU_NANO ||
                        TtsSettings.isVieNeuVoiceId(matchedVoice.id) -> AiTtsBackend.VIENEU_NANO
                    else -> AiTtsBackend.SHERPA_VITS
                }
            } else if (selectedBackend == AiTtsBackend.VIENEU_NANO && !hasVieNeuVoices && hasSherpaVoices) {
                selectedBackend = AiTtsBackend.SHERPA_VITS
            }
        } else if (!isAiVoice && selectedVoiceId != null && availableVoices.none { it.id == selectedVoiceId }) {
            selectedVoiceId = null
        }
    }

    val displayedVoices = if (isAiVoice) {
        availableVoices.filter { voice ->
            when (selectedBackend) {
                AiTtsBackend.VIENEU_TURBO -> voice.aiBackend == AiTtsBackend.VIENEU_TURBO
                AiTtsBackend.VIENEU_NANO -> voice.aiBackend == AiTtsBackend.VIENEU_NANO
                AiTtsBackend.SHERPA_VITS -> voice.aiBackend == AiTtsBackend.SHERPA_VITS || voice.aiBackend == null
            }
        }
    } else {
        availableVoices
    }

    val selectedVoice = displayedVoices.firstOrNull { it.id == selectedVoiceId }
        ?: availableVoices.firstOrNull { it.id == selectedVoiceId }
    val canUseSelection = !isAiVoice || selectedVoice?.isDownloaded == true
    val draft = baseSettings.copy(
        isConfigured = true,
        isAiVoice = isAiVoice,
        language = if (isAiVoice) "vi" else language,
        voiceId = selectedVoiceId,
        speed = speed,
        pitch = if (isAiVoice) 1.0f else pitch,
        dialogueVoiceId = dialogueVoiceId,
        femaleDialogueVoiceId = femaleDialogueVoiceId,
        readsWithEmotion = readsWithEmotion,
        rhythm = rhythm
    ).withVieNeuPreset(vieNeuPreset)
    val sampleLine = stringResource(R.string.audio_dialogue_line_sample)
    val togglePreview: (VoicePreview, TtsSettings) -> Unit = { next, settings ->
        if (preview.statusOf(next.owner, next.voiceId) != VoicePreviewStatus.IDLE) {
            onStopPreview()
        } else {
            // Lần nghe trước phải báo kết thúc xong rồi mới ghi lần mới, nếu không nó xóa mất trạng thái này.
            onStopPreview()
            preview = next
            onPreviewLine(sampleLine, settings, { preview = preview?.copy(isLoading = false) }, { preview = null })
        }
    }
    val dialogueVoices = availableVoices.filter { it.isDownloaded && draft.playableDialogueVoice(it.id) != null }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(stringResource(R.string.audio_setup_title), fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.tts_setup_subtitle))

            SetupSwitchRow(
                title = stringResource(R.string.tts_setup_book_only_title),
                description = stringResource(R.string.tts_setup_book_only_desc),
                checked = isBookOnly,
                onCheckedChange = { checked ->
                    isBookOnly = checked
                    // Bỏ giọng riêng thì quay về cài đặt chung, không biến giọng của sách này thành của mọi sách.
                    if (!checked) applySettings(scope.defaults)
                }
            )
            if (isBookOnly && scope.otherBooks.isNotEmpty()) {
                var showBooks by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { showBooks = true }) {
                        Text(stringResource(R.string.tts_setup_copy_from_book))
                    }
                    DropdownMenu(expanded = showBooks, onDismissRequest = { showBooks = false }) {
                        scope.otherBooks.forEach { source ->
                            DropdownMenuItem(
                                text = { Text(source.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                onClick = {
                                    showBooks = false
                                    applySettings(source.profile.resolve(scope.defaults))
                                }
                            )
                        }
                    }
                }
            }

            HorizontalDivider()
            Text(stringResource(R.string.audio_setup_section_engine), fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilterChip(
                    selected = isAiVoice,
                    onClick = {
                        if (!isAiVoice) {
                            isAiVoice = true
                            language = "vi"
                            pitch = 1.0f
                            selectedVoiceId = null
                        }
                    },
                    label = { Text(stringResource(R.string.tts_voice_ai)) },
                    leadingIcon = { Icon(Icons.Default.AutoAwesome, null, Modifier.size(18.dp)) },
                    modifier = Modifier.weight(1f),
                    colors = epubProFilterChipColors()
                )
                FilterChip(
                    selected = !isAiVoice,
                    onClick = {
                        if (isAiVoice) {
                            isAiVoice = false
                            selectedVoiceId = null
                        }
                    },
                    label = { Text(stringResource(R.string.profile_voice_system)) },
                    leadingIcon = { Icon(Icons.Default.PhoneAndroid, null, Modifier.size(18.dp)) },
                    modifier = Modifier.weight(1f),
                    colors = epubProFilterChipColors()
                )
            }

            if (isAiVoice && (hasVieNeuVoices || hasSherpaVoices || hasTurboVoices)) {
                Text(
                    text = stringResource(R.string.audio_ai_backend_label),
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp
                )
                if (hasTurboVoices) {
                    FilterChip(
                        selected = selectedBackend == AiTtsBackend.VIENEU_TURBO,
                        onClick = {
                            if (selectedBackend != AiTtsBackend.VIENEU_TURBO) {
                                selectedBackend = AiTtsBackend.VIENEU_TURBO
                                val turboList = availableVoices.filter { it.aiBackend == AiTtsBackend.VIENEU_TURBO }
                                selectedVoiceId = turboList.firstOrNull { it.isDownloaded }?.id
                                    ?: turboList.firstOrNull()?.id
                            }
                        },
                        label = { Text(stringResource(R.string.audio_ai_backend_vieneu_turbo), maxLines = 1) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = epubProFilterChipColors()
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilterChip(
                        selected = selectedBackend == AiTtsBackend.VIENEU_NANO,
                        enabled = hasVieNeuVoices,
                        onClick = {
                            if (selectedBackend != AiTtsBackend.VIENEU_NANO) {
                                selectedBackend = AiTtsBackend.VIENEU_NANO
                                val vieNeuList = availableVoices.filter { it.aiBackend == AiTtsBackend.VIENEU_NANO }
                                selectedVoiceId = vieNeuList.firstOrNull { it.isDownloaded }?.id
                                    ?: vieNeuList.firstOrNull()?.id
                            }
                        },
                        label = { Text(stringResource(R.string.audio_ai_backend_vieneu), maxLines = 1) },
                        modifier = Modifier.weight(1f),
                        colors = epubProFilterChipColors()
                    )
                    FilterChip(
                        selected = selectedBackend == AiTtsBackend.SHERPA_VITS,
                        enabled = hasSherpaVoices,
                        onClick = {
                            if (selectedBackend != AiTtsBackend.SHERPA_VITS) {
                                selectedBackend = AiTtsBackend.SHERPA_VITS
                                val sherpaList = availableVoices.filter {
                                    it.aiBackend == AiTtsBackend.SHERPA_VITS || it.aiBackend == null
                                }
                                selectedVoiceId = sherpaList.firstOrNull { it.isDownloaded }?.id
                                    ?: sherpaList.firstOrNull()?.id
                            }
                        },
                        label = { Text(stringResource(R.string.audio_ai_backend_sherpa), maxLines = 1) },
                        modifier = Modifier.weight(1f),
                        colors = epubProFilterChipColors()
                    )
                }
                if (!hasVieNeuVoices) {
                    Text(
                        text = stringResource(R.string.audio_ai_vieneu_unsupported),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider()
            Text(stringResource(R.string.audio_setup_section_language), fontWeight = FontWeight.SemiBold)
            // Xếp dọc vì tên giọng dài, chia đôi hàng ngang sẽ cắt chữ trên màn hẹp.
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.fillMaxWidth()) {
                    SetupSelector(
                        text = if (language == "en") stringResource(R.string.audio_lang_en) else stringResource(R.string.audio_lang_vi),
                        enabled = !isAiVoice,
                        onClick = { showLanguageMenu = true }
                    )
                    DropdownMenu(
                        expanded = showLanguageMenu && !isAiVoice,
                        onDismissRequest = { showLanguageMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.audio_lang_vi)) },
                            onClick = {
                                language = "vi"
                                selectedVoiceId = null
                                showLanguageMenu = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.audio_lang_en)) },
                            onClick = {
                                language = "en"
                                selectedVoiceId = null
                                showLanguageMenu = false
                            }
                        )
                    }
                }

                Box(Modifier.fillMaxWidth()) {
                    SetupSelector(
                        text = selectedVoice?.name
                            ?: if (isAiVoice) {
                                stringResource(R.string.tts_setup_select_voice_prompt)
                            } else {
                                stringResource(R.string.tts_setup_system_default_voice)
                            },
                        enabled = true,
                        onClick = { showVoiceMenu = true }
                    )
                    DropdownMenu(
                        expanded = showVoiceMenu,
                        onDismissRequest = { showVoiceMenu = false }
                    ) {
                        if (!isAiVoice) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.tts_setup_system_default_voice)) },
                                onClick = {
                                    selectedVoiceId = null
                                    showVoiceMenu = false
                                }
                            )
                        }
                        displayedVoices.forEach { voice ->
                            val stateText = if (voice.isDownloaded) {
                                stringResource(R.string.tts_setup_downloaded)
                            } else {
                                stringResource(R.string.tts_setup_hint_download_in_settings)
                            }
                            val subtitleText = if (!voice.description.isNullOrBlank()) {
                                "${voice.description} · $stateText"
                            } else {
                                stateText
                            }
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(voice.name)
                                        if (isAiVoice) {
                                            Text(
                                                subtitleText,
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                },
                                leadingIcon = if (selectedVoiceId == voice.id) {
                                    { Icon(Icons.Default.Check, contentDescription = null) }
                                } else null,
                                onClick = {
                                    selectedVoiceId = voice.id
                                    showVoiceMenu = false
                                }
                            )
                        }
                    }
                }
            }

            if (isAiVoice && selectedVoice != null && !selectedVoice.isDownloaded) {
                Text(
                    text = if (selectedVoice.aiBackend == AiTtsBackend.VIENEU_NANO || selectedVoice.aiBackend == AiTtsBackend.VIENEU_TURBO) {
                        stringResource(R.string.tts_setup_vieneu_missing_hint)
                    } else {
                        stringResource(R.string.tts_setup_hint_download_in_settings)
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider()
            Text(stringResource(R.string.audio_setup_section_tuning), fontWeight = FontWeight.SemiBold)
            SetupSlider(
                label = stringResource(R.string.audio_speech_rate),
                valueText = String.format("%.1fx", speed),
                value = speed,
                range = 0.5f..2.0f,
                steps = 15,
                onValueChange = { speed = it }
            )
            if (!isAiVoice) {
                SetupSlider(
                    label = stringResource(R.string.audio_speech_pitch),
                    valueText = String.format("%.1f", pitch),
                    value = pitch,
                    range = 0.5f..1.5f,
                    steps = 10,
                    onValueChange = { pitch = it }
                )
            } else if (selectedBackend == AiTtsBackend.VIENEU_NANO && hasVieNeuVoices) {
                Text(
                    text = stringResource(R.string.tts_setup_vieneu_preset_title),
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp
                )
                val showCustomChip = baseSettings.vieNeuPreset == VieNeuQualityPreset.CUSTOM ||
                    vieNeuPreset == VieNeuQualityPreset.CUSTOM
                val presetOptions = buildList {
                    add(VieNeuQualityPreset.FAST to R.string.audio_vieneu_preset_fast)
                    add(VieNeuQualityPreset.BALANCED to R.string.audio_vieneu_preset_balanced)
                    add(VieNeuQualityPreset.TURBO to R.string.audio_vieneu_preset_turbo)
                    if (showCustomChip) {
                        add(VieNeuQualityPreset.CUSTOM to R.string.audio_vieneu_preset_custom)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    presetOptions.chunked(2).forEach { rowItems ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowItems.forEach { (preset, labelRes) ->
                                FilterChip(
                                    selected = vieNeuPreset == preset,
                                    onClick = { vieNeuPreset = preset },
                                    label = { Text(stringResource(labelRes), maxLines = 1) },
                                    modifier = Modifier.weight(1f),
                                    colors = epubProFilterChipColors()
                                )
                            }
                            if (rowItems.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            HorizontalDivider()
            RhythmPicker(
                rhythm = rhythm,
                changesTempo = !isAiVoice || selectedBackend != AiTtsBackend.VIENEU_TURBO,
                canPreview = canUseSelection,
                onRhythmChange = { rhythm = it },
                onPreview = { onPreviewRhythm(draft) }
            )

            // Giọng lời thoại dùng chung đã chỉnh trong Cài đặt âm thanh; ở đây chỉ chỉnh riêng cho sách.
            if (isBookOnly && dialogueVoices.isNotEmpty()) {
                HorizontalDivider()
                Text(stringResource(R.string.audio_dialogue_title), fontWeight = FontWeight.SemiBold)
                SetupVoicePicker(
                    label = stringResource(R.string.audio_dialogue_voice_label),
                    defaultName = stringResource(R.string.audio_dialogue_same_as_narrator),
                    voices = dialogueVoices,
                    selectedId = dialogueVoiceId,
                    owner = VoicePreview.DIALOGUE,
                    preview = preview,
                    onSelected = { dialogueVoiceId = it },
                    onPreview = { togglePreview(VoicePreview(VoicePreview.DIALOGUE, it), draft.withDialogueVoice(it)) },
                    onStopPreview = onStopPreview
                )
                SetupVoicePicker(
                    label = stringResource(R.string.audio_dialogue_female_voice_label),
                    defaultName = stringResource(R.string.audio_dialogue_same_as_dialogue),
                    voices = dialogueVoices,
                    selectedId = femaleDialogueVoiceId,
                    owner = VoicePreview.FEMALE_DIALOGUE,
                    preview = preview,
                    onSelected = { femaleDialogueVoiceId = it },
                    onPreview = {
                        togglePreview(
                            VoicePreview(VoicePreview.FEMALE_DIALOGUE, it),
                            draft.withDialogueVoice(it, dialogueVoiceId)
                        )
                    },
                    onStopPreview = onStopPreview
                )
                SetupSwitchRow(
                    title = stringResource(R.string.audio_emotion_title),
                    description = stringResource(R.string.audio_emotion_desc),
                    checked = readsWithEmotion,
                    onCheckedChange = { readsWithEmotion = it }
                )
            }

            OutlinedButton(
                onClick = { onPreviewVoice(draft) },
                enabled = canUseSelection,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.VolumeUp, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.audio_test_play))
            }
            Button(
                onClick = { onStartListening(draft, isBookOnly) },
                enabled = canUseSelection,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                colors = ButtonDefaults.buttonColors()
            ) {
                Text(stringResource(R.string.tts_setup_start_listening), fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * Suy ra công nghệ giọng AI đang chọn từ mã giọng.
 *
 * @return Công nghệ của giọng AI; giọng hệ thống hoặc chưa chọn giọng thì là VieNeu Nano.
 */
private fun TtsSettings.selectedAiBackend(): AiTtsBackend = when {
    isAiVoice && TtsSettings.isVieNeuTurboVoiceId(voiceId) -> AiTtsBackend.VIENEU_TURBO
    !isAiVoice || TtsSettings.isVieNeuVoiceId(voiceId) || voiceId == null -> AiTtsBackend.VIENEU_NANO
    else -> AiTtsBackend.SHERPA_VITS
}

/**
 * Chọn nhịp đọc theo cảnh và nghe thử để so các mức.
 *
 * @param rhythm Mức đang chọn.
 * @param changesTempo Giọng đang chọn đổi được tốc độ từng câu.
 * @param canPreview Giọng đang chọn nghe thử được.
 * @param onRhythmChange Nhận mức mới.
 * @param onPreview Nghe thử đoạn mẫu theo mức đang chọn.
 */
@Composable
private fun RhythmPicker(
    rhythm: ReadingRhythm,
    changesTempo: Boolean,
    canPreview: Boolean,
    onRhythmChange: (ReadingRhythm) -> Unit,
    onPreview: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.tts_rhythm_title), fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReadingRhythm.entries.forEach { level ->
                FilterChip(
                    selected = rhythm == level,
                    onClick = { onRhythmChange(level) },
                    label = {
                        Text(
                            stringResource(
                                when (level) {
                                    ReadingRhythm.OFF -> R.string.tts_rhythm_off
                                    ReadingRhythm.LIGHT -> R.string.tts_rhythm_light
                                    ReadingRhythm.CLEAR -> R.string.tts_rhythm_clear
                                }
                            ),
                            maxLines = 1
                        )
                    },
                    modifier = Modifier.weight(1f),
                    colors = epubProFilterChipColors()
                )
            }
        }
        Text(
            text = stringResource(
                when (rhythm) {
                    ReadingRhythm.OFF -> R.string.tts_rhythm_off_desc
                    ReadingRhythm.LIGHT -> R.string.tts_rhythm_light_desc
                    ReadingRhythm.CLEAR ->
                        if (changesTempo) R.string.tts_rhythm_clear_desc else R.string.tts_rhythm_clear_turbo_desc
                }
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = onPreview, enabled = canPreview) {
            Icon(Icons.Default.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.tts_rhythm_preview))
        }
    }
}

/**
 * Hàng bật tắt có tên và mô tả, chạm chỗ nào trên hàng cũng được.
 *
 * @param title Tên lựa chọn.
 * @param description Mô tả ngắn.
 * @param checked Đang bật.
 * @param onCheckedChange Nhận trạng thái mới.
 */
@Composable
private fun SetupSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * Ô chọn một giọng lời thoại, nghe thử được giọng đang chọn và từng giọng trong danh sách.
 *
 * @param label Tên ô.
 * @param defaultName Tên của lựa chọn không dùng giọng riêng.
 * @param voices Các giọng chọn được.
 * @param selectedId Giọng đang chọn; giọng không có trong [voices] hiện như chưa chọn.
 * @param owner Nơi nghe thử của ô này, theo [VoicePreview.owner].
 * @param preview Lần nghe thử đang chạy.
 * @param onSelected Nhận mã giọng, `null` khi không dùng giọng riêng.
 * @param onPreview Nghe thử một giọng, `null` khi không dùng giọng riêng.
 * @param onStopPreview Dừng nghe thử, gọi khi danh sách đóng.
 */
@Composable
private fun SetupVoicePicker(
    label: String,
    defaultName: String,
    voices: List<TtsVoice>,
    selectedId: String?,
    owner: String,
    preview: VoicePreview?,
    onSelected: (String?) -> Unit,
    onPreview: (String?) -> Unit,
    onStopPreview: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = voices.firstOrNull { it.id == selectedId }
    val status = preview.statusOf(owner)
    val close = {
        expanded = false
        onStopPreview()
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 14.sp, modifier = Modifier.weight(1f))
            VoicePreviewTextButton(
                status = status,
                description = stringResource(R.string.voice_preview_named, selected?.name ?: defaultName),
                onClick = { if (status == VoicePreviewStatus.IDLE) onPreview(selected?.id) else onStopPreview() }
            )
        }
        Box(Modifier.fillMaxWidth()) {
            SetupSelector(
                text = selected?.name ?: defaultName,
                enabled = true,
                onClick = { expanded = true }
            )
            DropdownMenu(expanded = expanded, onDismissRequest = close) {
                (listOf(null to defaultName) + voices.map { it.id to it.name }).forEach { (id, name) ->
                    DropdownMenuItem(
                        text = { Text(name) },
                        leadingIcon = if (id == selected?.id) {
                            { Icon(Icons.Default.Check, contentDescription = null) }
                        } else null,
                        trailingIcon = {
                            VoicePreviewIconButton(
                                status = preview.statusOf(owner, id),
                                voiceName = name,
                                onClick = { onPreview(id) }
                            )
                        },
                        onClick = {
                            onSelected(id)
                            close()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SetupSelector(text: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (enabled) Icon(Icons.Default.KeyboardArrowDown, contentDescription = null)
        }
    }
}

@Composable
private fun SetupSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label)
            Text(valueText, fontWeight = FontWeight.Bold)
        }
        Slider(value, onValueChange, valueRange = range, steps = steps, colors = epubProSliderColors())
    }
}
