package com.iris.localai.ui.toolbox
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.text.selection.SelectionContainer
import com.iris.localai.ui.components.Fold
import com.iris.localai.ui.components.rememberLast
import com.iris.localai.ui.motion.IrisMotion
import com.iris.localai.ui.motion.motion
import com.iris.localai.ui.theme.LocalReduceMotion

import androidx.compose.ui.draw.clip

import androidx.compose.foundation.horizontalScroll

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.iris.localai.I18n
import com.iris.localai.R
import com.iris.localai.floating.FloatingService
import com.iris.localai.ui.chat.ChatViewModel
import com.iris.localai.ui.components.IrisButton
import com.iris.localai.ui.components.IrisButtonStyle
import com.iris.localai.ui.components.IrisCard
import com.iris.localai.ui.components.ScrollBody
import com.iris.localai.ui.components.SectionTitle
import com.iris.localai.ui.components.SettingsGroup
import com.iris.localai.ui.components.SettingsRow
import com.iris.localai.ui.components.SliderRow
import com.iris.localai.ui.components.SubpageScaffold
import com.iris.localai.ui.components.Divider
import com.iris.localai.ui.components.GroupFootnote
import com.iris.localai.ui.components.SwitchRow
import com.iris.localai.ui.components.irisTextFieldColors
import com.iris.localai.ui.feedback.FeedbackEvent
import com.iris.localai.ui.feedback.rememberIrisFeedback
import com.iris.localai.ui.icons.IrisIcons
import com.iris.localai.ui.theme.Iris
import com.iris.localai.ui.theme.IrisDimens
import com.iris.localai.ui.theme.IrisRadius
import com.iris.localai.ui.theme.IrisType
import kotlinx.coroutines.launch
import java.io.File

/** 3.0 AI 工具箱：功能方块网格（每两格一行）。加新功能 = 在 tools 列表里加一项，需要独立页的再在 when(open) 里接上。 */
private data class Tool(val id: String, val icon: ImageVector, val title: String, val sub: String)

/**
 * 3.4.0 工具页：按组排（语音 / 效率），组内最近用过的排前面。「生图」在侧栏已有入口，这里不再重复。
 * 纯逻辑，单测覆盖。
 */
object ToolboxCatalog {
    enum class Group { VOICE, UTIL }
    /** 工具 id → 所在组（顺序 = 默认顺序）。 */
    val TOOLS: List<Pair<String, Group>> = listOf(
        "tts" to Group.VOICE, "stt" to Group.VOICE,
        "pet" to Group.UTIL, "plugin" to Group.UTIL, "find" to Group.UTIL,
    )
    const val PREFS = "toolbox"
    const val KEY_RECENT = "recent"
    /** 组内排序：最近用过的在前（[recent] 最新在前），没用过的按默认顺序。 */
    fun ordered(group: Group, recent: List<String>): List<String> {
        val ids = TOOLS.filter { it.second == group }.map { it.first }
        return ids.sortedBy { id -> recent.indexOf(id).let { if (it < 0) Int.MAX_VALUE else it } }
    }
    /** 记一次使用：放到最前，去重。 */
    fun touch(recent: List<String>, id: String): List<String> = (listOf(id) + recent.filter { it != id }).take(TOOLS.size)
    fun parse(s: String?): List<String> = s.orEmpty().split(',').map { it.trim() }.filter { id -> id.isNotEmpty() && TOOLS.any { it.first == id } }
}

@Composable
fun ToolboxPage(chat: ChatViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    androidx.activity.compose.BackHandler(open != null) { open = null }
    val floating by FloatingService.running.collectAsStateWithLifecycle()
    when (open) {
        "tts" -> SubpageScaffold(I18n.s(R.string.v30_tb_tts), { open = null }) { ScrollBody { TtsSection(chat) } }
        "stt" -> SubpageScaffold(I18n.s(R.string.v30_tb_stt), { open = null }) { ScrollBody { SttSection(chat) } }
        "find" -> SubpageScaffold(I18n.s(R.string.v30_tb_find), { open = null }) { ScrollBody { FindSection() } }
        "float" -> SubpageScaffold(I18n.s(R.string.v30_floating), { open = null }) { ScrollBody { PetSection(chat, floating) } }
        "pet" -> SubpageScaffold(I18n.s(R.string.v30_floating), { open = null }) { ScrollBody { PetSection(chat, floating) } }
        "plugin" -> com.iris.localai.ui.plugins.PluginsPage(onBack = { open = null })
        else -> {
            val tools = listOf(
                Tool("pet", IrisIcons.Spark, I18n.s(R.string.v30_floating), if (floating) I18n.s(R.string.v340_tb_float_on) else I18n.s(R.string.v30_tb_float_sub2)),
                Tool("tts", IrisIcons.Sound, I18n.s(R.string.v30_tb_tts), I18n.s(R.string.v30_tb_tts_sub)),
                Tool("stt", IrisIcons.Chat, I18n.s(R.string.v30_tb_stt), I18n.s(R.string.v30_tb_stt_sub)),
                Tool("plugin", IrisIcons.Plug, I18n.s(R.string.plg_title), I18n.s(R.string.plg_tb_sub)),
                Tool("find", IrisIcons.Search, I18n.s(R.string.v30_tb_find), I18n.s(R.string.v30_tb_find_sub)),
            ).associateBy { it.id }
            val prefs = remember { ctx.getSharedPreferences(ToolboxCatalog.PREFS, android.content.Context.MODE_PRIVATE) }
            var recent by remember { mutableStateOf(ToolboxCatalog.parse(prefs.getString(ToolboxCatalog.KEY_RECENT, null))) }
            fun tap(id: String) {
                recent = ToolboxCatalog.touch(recent, id)
                prefs.edit().putString(ToolboxCatalog.KEY_RECENT, recent.joinToString(",")).apply()
                open = id
            }
            val groupTitle = mapOf(
                ToolboxCatalog.Group.VOICE to I18n.s(R.string.v340_tb_g_voice),
                ToolboxCatalog.Group.UTIL to I18n.s(R.string.v340_tb_g_util),
            )
            SubpageScaffold(I18n.s(R.string.v30_toolbox), onBack) {
                ScrollBody {
                    ToolboxCatalog.Group.entries.forEach { g ->
                        SectionTitle(groupTitle.getValue(g))
                        Column(Modifier.fillMaxWidth().padding(horizontal = IrisDimens.groupGutter), verticalArrangement = Arrangement.spacedBy(IrisDimens.space12)) {
                            ToolboxCatalog.ordered(g, recent).mapNotNull { tools[it] }.chunked(2).forEach { row ->
                                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(IrisDimens.space12)) {
                                    row.forEach { t -> ToolTile(t.icon, t.title, t.sub, Modifier.weight(1f).fillMaxHeight()) { tap(t.id) } }
                                    if (row.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 1.0.2-xiaoai：桌宠页。悬浮球和桌宠是同一个东西——同一个悬浮窗口，
 * 开着桌宠就把小球换成会动的形象，点它照样弹出翻译 / 识屏 / 问 AI。
 */
@Composable
private fun PetSection(chat: ChatViewModel, running: Boolean) {
    val ctx = LocalContext.current
    val st = chat.settings.collectAsStateWithLifecycle().value
    // 从系统授权页回来时重新读权限
    var tick by remember { mutableStateOf(0) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    val canDraw = remember(tick) { FloatingService.canDraw(ctx) }
    val a11y = remember(tick) { com.iris.localai.agent.gui.android.IrisAccessibilityService.connected }
    Spacer(Modifier.height(IrisDimens.space8))
    val pets = remember { (ctx.applicationContext as com.iris.localai.IrisApp).container.pets }
    var petOn by remember { mutableStateOf(pets.enabled) }
    var packs by remember { mutableStateOf(pets.list()) }
    var activePack by remember { mutableStateOf(pets.active()) }
    var petSize by remember { mutableStateOf(pets.sizeDp.takeIf { it > 0 } ?: (pets.active()?.sizeDp ?: 112)) }
    var petError by remember { mutableStateOf<String?>(null) }
    var whisperOn by remember { mutableStateOf(pets.whisperOn) }
    var sleeping by remember { mutableStateOf(pets.sleeping) }
    var statusOn by remember { mutableStateOf(pets.statusOn) }
    var physicsOn by remember { mutableStateOf(pets.physicsOn) }
    var roamOn by remember { mutableStateOf(pets.roamOn) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val zipPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri: android.net.Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("打不开这个文件")
                    pets.install(bytes).getOrThrow()
                }
            }
            r.fold(
                onSuccess = { p ->
                    packs = pets.list(); pets.activeId = p.id; activePack = p; petError = null
                    FloatingService.restart(ctx)
                },
                onFailure = { e -> petError = e.message ?: "导入失败" },
            )
        }
    }

    SettingsGroup {
        SwitchRow(I18n.s(R.string.v31_fl_set_on), running, subtitle = if (canDraw) null else I18n.s(R.string.v31_fl_perm), icon = IrisIcons.Spark) { on ->
            when {
                !on -> FloatingService.stop(ctx)
                !FloatingService.canDraw(ctx) -> runCatching { ctx.startActivity(FloatingService.permissionIntent(ctx)) }
                else -> FloatingService.start(ctx)
            }
        }
        SwitchRow(I18n.s(R.string.pet_use), petOn, subtitle = I18n.s(R.string.pet_use_sub), icon = IrisIcons.Image) { on ->
            pets.setEnabled(on); petOn = on
            // 形象换了要重建窗口才看得见
            if (FloatingService.running.value) FloatingService.restart(ctx)
        }
    }

    if (petOn) {
        SectionTitle(I18n.s(R.string.pet_look))
        SettingsGroup {
            packs.forEachIndexed { i, p ->
                if (i > 0) Divider()
                val selected = p.id == activePack?.id
                SettingsRow(
                    p.name,
                    subtitle = (p.attribution().ifBlank { I18n.s(R.string.pet_no_author) } + " · " + I18n.s(R.string.pet_frame_count, p.allFrames().size)),
                    onClick = {
                        pets.activeId = p.id; activePack = p
                        if (FloatingService.running.value) FloatingService.restart(ctx)
                    },
                    trailing = { if (selected) Text(I18n.s(R.string.pet_current), style = IrisType.secondary, color = Iris.colors.accent) },
                )
            }
            Divider()
            SettingsRow(I18n.s(R.string.pet_import), subtitle = I18n.s(R.string.pet_import_sub), icon = IrisIcons.File, onClick = { zipPicker.launch("*/*") })
            activePack?.takeIf { !it.builtin }?.let { p ->
                Divider()
                SettingsRow(I18n.s(R.string.plg_delete), subtitle = p.name, onClick = {
                    pets.uninstall(p.id); packs = pets.list(); activePack = pets.active(); petError = null
                    if (FloatingService.running.value) FloatingService.restart(ctx)
                }, titleColor = Iris.colors.danger)
            }
        }
        petError?.let { GroupFootnote("⚠️ $it") }
        GroupFootnote(I18n.s(R.string.pet_credit))

        SectionTitle(I18n.s(R.string.pet_ai_section))
        SettingsGroup {
            SettingsRow(
                I18n.s(R.string.pet_ai_make),
                subtitle = I18n.s(R.string.pet_ai_make_sub),
                icon = IrisIcons.Spark,
                onClick = {
                    // 不用另做一套造宠界面：把这句丢给聊天里的智能体，它按 make-pet 技能干活
                    clipboard.setText(AnnotatedString(I18n.s(R.string.pet_ai_prompt)))
                    android.widget.Toast.makeText(ctx, I18n.s(R.string.pet_ai_copied), android.widget.Toast.LENGTH_SHORT).show()
                },
            )
        }
        GroupFootnote(I18n.s(R.string.pet_ai_note))

        SettingsGroup {
            SliderRow(I18n.s(R.string.pet_size), petSize.toFloat(), 56f..200f, "$petSize dp", steps = 11) { v ->
                petSize = v.toInt(); pets.sizeDp = petSize
                if (FloatingService.running.value) FloatingService.restart(ctx)
            }
        }

        SectionTitle(I18n.s(R.string.pet_behavior))
        SettingsGroup {
            SwitchRow(I18n.s(R.string.pet_whisper_on), whisperOn, subtitle = I18n.s(R.string.pet_whisper_sub), icon = IrisIcons.Chat) { on ->
                whisperOn = on; pets.whisperOn = on
            }
            Divider()
            SwitchRow(I18n.s(R.string.pet_status_on), statusOn, subtitle = I18n.s(R.string.pet_status_sub), icon = IrisIcons.Spark) { on ->
                statusOn = on; pets.statusOn = on
            }
            Divider()
            SwitchRow(I18n.s(R.string.pet_physics_on), physicsOn, subtitle = I18n.s(R.string.pet_physics_sub), icon = IrisIcons.Send) { on ->
                physicsOn = on; pets.physicsOn = on
            }
            Divider()
            SwitchRow(I18n.s(R.string.pet_roam_on), roamOn, subtitle = I18n.s(R.string.pet_roam_sub), icon = IrisIcons.Globe) { on ->
                roamOn = on; pets.roamOn = on
            }
            Divider()
            SwitchRow(I18n.s(R.string.pet_sleep), sleeping, subtitle = I18n.s(R.string.pet_sleep_sub), icon = IrisIcons.Clock) { on ->
                sleeping = on; pets.sleeping = on
                if (FloatingService.running.value) FloatingService.restart(ctx)
            }
        }
        GroupFootnote(I18n.s(R.string.pet_physics_note))
    }

    SectionTitle(I18n.s(R.string.pet_more))
    SettingsGroup {
        SwitchRow(I18n.s(R.string.v31_fl_set_peek), st.floatPeek) { on -> chat.updateSettings { it.copy(floatPeek = on) } }
        if (!petOn) {
            SliderRow(I18n.s(R.string.v31_fl_set_size), st.floatSize.toFloat(), 40f..64f, "${st.floatSize} dp", steps = 5) { v -> chat.updateSettings { it.copy(floatSize = v.toInt()) } }
        }
    }
    SectionTitle(I18n.s(R.string.v31_fl_set_menu))
    SettingsGroup {
        val names = mapOf(
            com.iris.localai.floating.FloatingLogic.Mode.TRANSLATE to I18n.s(R.string.v31_fl_tr_screen),
            com.iris.localai.floating.FloatingLogic.Mode.SCREEN to I18n.s(R.string.v30_fl_screen),
            com.iris.localai.floating.FloatingLogic.Mode.ASK to I18n.s(R.string.v30_fl_ask),
        )
        com.iris.localai.floating.FloatingLogic.MENU.forEach { m ->
            SwitchRow(names.getValue(m), m.name in st.floatItems) { on ->
                chat.updateSettings { it.copy(floatItems = if (on) it.floatItems + m.name else it.floatItems - m.name) }
            }
        }
    }
    if (!a11y) {
        Spacer(Modifier.height(IrisDimens.space12))
        SettingsGroup {
            SettingsRow(I18n.s(R.string.v31_fl_a11y), onClick = {
                runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            })
        }
    }
}

@Composable
private fun ToolTile(icon: ImageVector, title: String, sub: String, modifier: Modifier, onClick: () -> Unit) {
    val c = Iris.colors
    IrisCard(modifier.clickable(onClick = onClick)) {
        Column(Modifier.fillMaxWidth().padding(IrisDimens.space16)) {
            Box(Modifier.size(40.dp).background(c.accent.copy(alpha = 0.12f), IrisRadius.mediumShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = c.accent, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(IrisDimens.space12))
            // 3.0.1 r2: name first (SemiBold), the one-line use steps back to tertiary
            Text(title, style = IrisType.label.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = c.text)
            Spacer(Modifier.height(IrisDimens.space2))
            Text(sub, style = IrisType.caption, color = c.textTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TtsSection(chat: ChatViewModel) {
    val c = Iris.colors
    var text by rememberSaveable { mutableStateOf("") }
    val speaking by chat.speakingMessageId.collectAsStateWithLifecycle()
    Spacer(Modifier.height(IrisDimens.space8)) // 3.4.0：页标题已有名字，不再重复一行小标题
    SettingsGroup {
        Column(Modifier.padding(IrisDimens.space16)) {
            OutlinedTextField(
                text, { text = it }, colors = irisTextFieldColors(), textStyle = IrisType.body.copy(color = c.text),
                placeholder = { Text(I18n.s(R.string.v30_tb_tts_hint), color = c.textTertiary) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 220.dp),
            )
            Spacer(Modifier.height(IrisDimens.space12))
            Row(horizontalArrangement = Arrangement.spacedBy(IrisDimens.space8)) {
                if (speaking == TB_SPEAK_ID) IrisButton(I18n.s(R.string.v30_island_stop), { chat.stopSpeaking() }, compact = true, style = IrisButtonStyle.Tonal)
                else IrisButton(I18n.s(R.string.v30_tb_speak), { chat.speakText(text, TB_SPEAK_ID) }, compact = true, enabled = text.isNotBlank(), icon = IrisIcons.Sound)
            }
        }
    }
}

private const val TB_SPEAK_ID = "toolbox-tts"

@Composable
private fun SttSection(chat: ChatViewModel) {
    val c = Iris.colors
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val haptic = rememberIrisFeedback()
    var result by rememberSaveable { mutableStateOf("") }
    var holding by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val st = chat.settings.collectAsStateWithLifecycle().value
    val lang = st.asrLanguage
    // 3.0.0：第一次在工具箱里用语音转文本时先申请麦克风权限（以前直接 start，没权限就什么都不发生）
    val ctx = LocalContext.current
    var micDenied by remember { mutableStateOf(false) }
    val micLauncher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok -> micDenied = !ok }
    // Beta2：可选识别模型——列出已装的语音识别包，点选即设为当前（与 模型 页 的选择同一设置）
    val packStates by chat.voiceStore.states.collectAsStateWithLifecycle()
    val asrPacks = remember(packStates) {
        com.iris.localai.voice.VoicePack.entries.filter { it.kind == com.iris.localai.voice.VoiceKind.ASR && packStates[it] == com.iris.localai.voice.PackState.Installed }
    }
    val activeAsr = remember(packStates, st.asrPack) { chat.voiceStore.active(com.iris.localai.voice.VoiceKind.ASR, st.asrPack) }
    Spacer(Modifier.height(IrisDimens.space8)) // 3.4.0：页标题已有名字，不再重复一行小标题
    SettingsGroup {
        Column(Modifier.padding(IrisDimens.space16)) {
            Text(I18n.s(R.string.v30b2_stt_model), style = IrisType.caption, color = c.textSecondary)
            Spacer(Modifier.height(IrisDimens.space8))
            if (asrPacks.isEmpty()) Text(I18n.s(R.string.v30b2_stt_none), style = IrisType.body, color = c.textTertiary)
            else Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(IrisDimens.space8)) {
                asrPacks.forEach { p ->
                    val sel = p == activeAsr
                    Box(
                        Modifier.clip(IrisRadius.pillShape)
                            .background(com.iris.localai.ui.motion.selectTint(if (sel) c.accentContainer else c.surfaceVariant))
                            .clickable(enabled = !holding && !busy) { chat.useAsrPack(p.id) }
                            .padding(horizontal = IrisDimens.space12, vertical = IrisDimens.space6),
                    ) { Text(p.title, style = IrisType.labelSmall, color = com.iris.localai.ui.motion.selectTint(if (sel) c.onAccentContainer else c.textSecondary)) }
                }
            }
            Spacer(Modifier.height(IrisDimens.space12))
            Box(
                Modifier.fillMaxWidth().height(52.dp)
                    .background(com.iris.localai.ui.motion.selectTint(if (holding) c.accent else c.surfaceVariant, "pttBg"), IrisRadius.pillShape)
                    .pointerInput(lang) {
                        detectTapGestures(onPress = {
                            if (busy) return@detectTapGestures
                            if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                micLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
                                return@detectTapGestures
                            }
                            micDenied = false
                            holding = true; haptic.perform(FeedbackEvent.LISTEN_START)
                            chat.dictation.warmLanguage = lang
                            chat.dictation.start()
                            tryAwaitRelease()
                            holding = false; haptic.perform(FeedbackEvent.LISTEN_STOP)
                            busy = true
                            scope.launch {
                                val t = runCatching { chat.dictation.finish(lang) }.getOrDefault("")
                                result = com.iris.localai.voice.DictationText.join(result, t)
                                busy = false
                            }
                        })
                    },
                contentAlignment = Alignment.Center,
            ) {
                val reduce = LocalReduceMotion.current
                val fg = com.iris.localai.ui.motion.selectTint(if (holding) c.onAccent else c.text, "pttFg")
                AnimatedContent(
                    when { holding -> I18n.s(R.string.v30_ptt_release); busy -> I18n.s(R.string.v30_tb_recognizing); else -> I18n.s(R.string.v30_ptt_hold) },
                    transitionSpec = { motion(reduce) { IrisMotion.crossfade() } }, label = "ptt",
                ) { t -> Text(t, style = IrisType.label, color = fg) }
            }
            if (micDenied) {
                Spacer(Modifier.height(IrisDimens.space8))
                Text(I18n.s(R.string.b30_mic_denied), style = IrisType.caption, color = c.danger)
            }
            // 清空时收起，退场期间仍显示最后一段
            val shownResult = rememberLast(result.ifBlank { null }).orEmpty()
            Fold(result.isNotBlank()) {
                Column {
                    Spacer(Modifier.height(IrisDimens.space12))
                    SelectionContainer { Text(shownResult, style = IrisType.body, color = c.text) }
                    Row(Modifier.padding(top = IrisDimens.space8), horizontalArrangement = Arrangement.spacedBy(IrisDimens.space8)) {
                        IrisButton(I18n.s(R.string.v30_fl_copy), { clipboard.setText(AnnotatedString(shownResult)) }, compact = true, style = IrisButtonStyle.Tonal, icon = IrisIcons.Copy)
                        IrisButton(I18n.s(R.string.v30_tb_to_chat), { chat.setDraft(shownResult) }, compact = true, style = IrisButtonStyle.Tonal, icon = IrisIcons.Chat)
                        IrisButton(I18n.s(R.string.v30_tb_clear), { result = "" }, compact = true, style = IrisButtonStyle.Text)
                    }
                }
            }
        }
    }
}

@Composable
private fun FindSection() {
    val c = Iris.colors
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var q by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<FileFinder.Hit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    // 从系统「全部文件访问」页回来时重新读权限
    var access by remember { mutableStateOf(FileFinder.hasAccess()) }
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) FileFinder.release()
            if (e == Lifecycle.Event.ON_RESUME) access = FileFinder.hasAccess()
        }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o); FileFinder.release() }
    }
    Spacer(Modifier.height(IrisDimens.space8)) // 3.4.0：页标题已有名字，不再重复一行小标题
    if (!access) {
        SettingsGroup {
            Column(Modifier.padding(IrisDimens.space16)) {
                Text(I18n.s(R.string.b30_find_perm), style = IrisType.body, color = c.text)
                Spacer(Modifier.height(IrisDimens.space8))
                IrisButton(I18n.s(R.string.b30_find_perm_go), { com.iris.localai.ui.models.openAllFilesAccess(ctx) }, compact = true, icon = IrisIcons.Folder)
            }
        }
        Spacer(Modifier.height(IrisDimens.space12))
    }
    SettingsGroup {
        Column(Modifier.padding(IrisDimens.space16)) {
            // 3.4.0：语义搜索已开时不再重复说明，只在没开时告诉怎么开
            if (!FileFinder.semanticAvailable()) {
                Text(I18n.s(R.string.v30_tb_find_kw), style = IrisType.caption, color = c.textSecondary)
                Spacer(Modifier.height(IrisDimens.space8))
            }
            OutlinedTextField(
                q, { q = it }, singleLine = true, colors = irisTextFieldColors(), textStyle = IrisType.body.copy(color = c.text),
                placeholder = { Text(I18n.s(R.string.v30_tb_find_hint), color = c.textTertiary) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(IrisDimens.space8))
            IrisButton(
                if (searching) I18n.s(R.string.v30_tb_searching) else I18n.s(R.string.v30_fl_search),
                { searching = true; scope.launch { hits = runCatching { FileFinder.search(q) }.getOrDefault(emptyList()); searching = false; searched = true } },
                compact = true, enabled = q.isNotBlank() && !searching, icon = IrisIcons.Search,
            )
        }
        if (searched && hits.isEmpty()) SettingsRow(I18n.s(R.string.v30_fl_nothing))
        hits.take(20).forEach { h ->
            SettingsRow(
                h.file.name, subtitle = h.file.parent.orEmpty().substringAfter("/0/"), subtitleMaxLines = 1,
                icon = if (FindScore.kindWords(h.file.extension).startsWith("照片")) IrisIcons.Image else IrisIcons.File,
                onClick = { openFile(ctx, h.file) },
            )
        }
    }
}

private fun openFile(ctx: android.content.Context, f: File) {
    runCatching {
        val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), f.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
