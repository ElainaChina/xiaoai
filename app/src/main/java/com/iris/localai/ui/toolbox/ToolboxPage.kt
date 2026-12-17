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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.mutableIntStateOf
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
 * 1.0.2-xiaoai 第 6 包：桌宠设置页重做成「预览舞台 + 四段控制台」。
 *
 * 上面永远是一块预览：跟桌面上那个用的是同一套播放器、同一个形象包，所见即所得；
 * 下面四个分段——形象 / 外观 / 行为 / 高级——把原来二十几行平铺的开关收进去，
 * 每屏只留一小组同类设置，不再一条长列表滚到底。
 */
private val PET_TABS = listOf(
    R.string.pet_tab_look, R.string.pet_tab_view, R.string.pet_tab_act, R.string.pet_tab_adv,
)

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
    val pets = remember { (ctx.applicationContext as com.iris.localai.IrisApp).container.pets }

    var petOn by remember { mutableStateOf(pets.enabled) }
    var packs by remember { mutableStateOf(pets.list()) }
    var activePack by remember { mutableStateOf(pets.active()) }
    var petSize by remember { mutableStateOf((pets.sizeDp.takeIf { it > 0 } ?: (pets.active()?.sizeDp ?: 112)).coerceIn(56, 140)) }
    var petError by remember { mutableStateOf<String?>(null) }
    var whisperOn by remember { mutableStateOf(pets.whisperOn) }
    var sleeping by remember { mutableStateOf(pets.sleeping) }
    var statusOn by remember { mutableStateOf(pets.statusOn) }
    var roamOn by remember { mutableStateOf(pets.roamOn) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var tryAction by remember { mutableStateOf("idle") }
    var trySeq by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    // 换形象 / 改大小后，桌面上的窗口要重建才看得见；预览靠 key(pack.id) 自己重来
    fun refresh(restart: Boolean = true) {
        packs = pets.list(); activePack = pets.active()
        if (restart && FloatingService.running.value) FloatingService.restart(ctx)
    }

    // ---- Live2D：模型库和帧包分开存，选中哪个就画哪个
    val l2d = remember { (ctx.applicationContext as com.iris.localai.IrisApp).container.l2d }
    var l2dList by remember { mutableStateOf(l2d.list()) }
    var l2dActive by remember { mutableStateOf(l2dList.firstOrNull { it.id == l2d.activeId }) }

    val l2dPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri: android.net.Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val name = runCatching {
                        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                            val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            if (i >= 0 && c.moveToFirst()) c.getString(i) else null
                        }
                    }.getOrNull() ?: "model.zip"
                    l2d.importZip({ ctx.contentResolver.openInputStream(uri) }, name).getOrThrow()
                }
            }
            r.fold(
                onSuccess = { m ->
                    l2d.activeId = m.id; l2dList = l2d.list(); l2dActive = m
                    petError = null
                    pets.setEnabled(true); petOn = true
                    if (FloatingService.running.value) FloatingService.restart(ctx)
                    android.widget.Toast.makeText(ctx, "已导入「${'$'}{m.name}」", android.widget.Toast.LENGTH_SHORT).show()
                },
                onFailure = { e -> petError = "Live2D：" + (e.message ?: "导入失败") },
            )
        }
    }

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
                onSuccess = { p -> pets.activeId = p.id; refresh(); petError = null },
                onFailure = { e -> petError = e.message ?: "导入失败" },
            )
        }
    }

    Spacer(Modifier.height(IrisDimens.space4))

    // ---- 总开关：桌宠 / 悬浮球是同一个悬浮窗，开它就是把它放到屏幕上
    SettingsGroup {
        SwitchRow(I18n.s(R.string.v31_fl_set_on), running, subtitle = if (canDraw) null else I18n.s(R.string.v31_fl_perm), icon = IrisIcons.Spark) { on ->
            when {
                !on -> FloatingService.stop(ctx)
                !FloatingService.canDraw(ctx) -> runCatching { ctx.startActivity(FloatingService.permissionIntent(ctx)) }
                else -> FloatingService.start(ctx)
            }
        }
    }
    Spacer(Modifier.height(IrisDimens.space12))

    // ---- 两种形态：圆点还是桌宠。原来那个「用桌宠形象」开关就是它，挪上来当主切换
    PetModeTabs(petOn) { want ->
        pets.setEnabled(want); petOn = want
        if (FloatingService.running.value) FloatingService.restart(ctx)
    }
    Spacer(Modifier.height(IrisDimens.space12))

    // ---- 预览舞台：两种形态共用这一块。现在是球就画球，是桌宠就画桌宠，所见即所得
    PetStage(
        pack = activePack,
        l2d = l2dActive,
        sizeDp = petSize,
        ballSizeDp = st.floatSize,
        asPet = petOn,
        store = pets,
        action = tryAction,
        seq = trySeq,
    )
    Spacer(Modifier.height(IrisDimens.space12))

    // ---- 动作试演：只有「桌宠」形态才有动作；只列这个形象真有的，免得按了跟待机一样
    if (petOn) {
        val tryList = listOf(
            "idle" to R.string.pet_try_idle,
            "head" to R.string.pet_try_head,
            "sleep" to R.string.pet_try_sleep,
            "happy" to R.string.pet_try_happy,
            "sad" to R.string.pet_try_sad,
        ).filter { petHasAction(activePack, it.first) }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = IrisDimens.groupGutter),
            horizontalArrangement = Arrangement.spacedBy(IrisDimens.space8),
        ) {
            tryList.forEach { (key, label) ->
                val on = tryAction == key
                Box(
                    Modifier.weight(1f).clip(IrisRadius.pillShape)
                        .background(com.iris.localai.ui.motion.selectTint(if (on) Iris.colors.accentContainer else Iris.colors.surfaceVariant))
                        .clickable { tryAction = key; trySeq++ }
                        .padding(vertical = IrisDimens.space6),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        I18n.s(label), style = IrisType.labelSmall,
                        color = com.iris.localai.ui.motion.selectTint(if (on) Iris.colors.onAccentContainer else Iris.colors.textSecondary),
                    )
                }
            }
        }
        Spacer(Modifier.height(IrisDimens.space12))
    } else {
        GroupFootnote(I18n.s(R.string.pet_ball_hint))
        Spacer(Modifier.height(IrisDimens.space12))
    }

    // ---- 四段控制台
    PetTabs(tab) { tab = it }
    Spacer(Modifier.height(IrisDimens.space4))

    when (tab) {
        0 -> PetLookTab(
            packs = packs, activeId = activePack?.id, petError = petError,
            l2dModels = l2dList,
            l2dActiveId = l2dActive?.id ?: "",
            onL2dPick = { m -> l2d.activeId = m.id; l2dActive = m; refresh() },
            onL2dDelete = { m ->
                l2d.remove(m.id)
                l2dList = l2d.list()
                if (l2dActive?.id == m.id) l2dActive = null
                if (l2dList.isEmpty()) l2d.activeId = ""
                if (FloatingService.running.value) FloatingService.restart(ctx)
                android.widget.Toast.makeText(ctx, "已删除「" + m.name + "」", android.widget.Toast.LENGTH_SHORT).show()
            },
            onL2dOff = { l2d.activeId = ""; l2dActive = null; refresh() },
            onL2dImport = { l2dPicker.launch("application/zip") },
            onPick = { p -> pets.activeId = p.id; refresh() },
            onImport = { zipPicker.launch("*/*") },
            onAiMake = {
                clipboard.setText(AnnotatedString(I18n.s(R.string.pet_ai_prompt)))
                android.widget.Toast.makeText(ctx, I18n.s(R.string.pet_ai_copied), android.widget.Toast.LENGTH_SHORT).show()
            },
            onInstalled = { name -> petError = null; refresh(); scope.launch { android.widget.Toast.makeText(ctx, I18n.s(R.string.pet_downloaded, name), android.widget.Toast.LENGTH_SHORT).show() } },
            onError = { petError = it },
            store = pets,
        )

        1 -> {
            SettingsGroup {
                if (petOn) {
                    SliderRow(I18n.s(R.string.pet_size), petSize.toFloat(), 56f..140f, "$petSize dp", steps = 12) { v ->
                        petSize = v.toInt(); pets.sizeDp = petSize
                        if (FloatingService.running.value) FloatingService.restart(ctx)
                    }
                } else {
                    SliderRow(I18n.s(R.string.v31_fl_set_size), st.floatSize.toFloat(), 40f..64f, "${st.floatSize} dp", steps = 5) { v ->
                        chat.updateSettings { it.copy(floatSize = v.toInt()) }
                    }
                }
            }
            SettingsGroup {
                SwitchRow(I18n.s(R.string.v31_fl_set_peek), st.floatPeek, subtitle = I18n.s(R.string.pet_peek_sub)) { on ->
                    chat.updateSettings { it.copy(floatPeek = on) }
                }
            }
            GroupFootnote(I18n.s(R.string.pet_size_note))
        }

        2 -> {
            SettingsGroup {
                SwitchRow(I18n.s(R.string.pet_whisper_on), whisperOn, subtitle = I18n.s(R.string.pet_whisper_sub), icon = IrisIcons.Chat) { on ->
                    whisperOn = on; pets.whisperOn = on
                }
                Divider()
                SwitchRow(I18n.s(R.string.pet_status_on), statusOn, subtitle = I18n.s(R.string.pet_status_sub), icon = IrisIcons.Spark) { on ->
                    statusOn = on; pets.statusOn = on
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
            GroupFootnote(I18n.s(R.string.pet_gesture_tip))
        }

        else -> {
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
            SettingsGroup {
                SettingsRow(
                    I18n.s(R.string.pet_clear_cache), subtitle = I18n.s(R.string.pet_clear_cache_sub), icon = IrisIcons.Storage,
                    onClick = {
                        pets.clearCache()
                        if (FloatingService.running.value) FloatingService.restart(ctx)
                        android.widget.Toast.makeText(ctx, I18n.s(R.string.pet_cleared), android.widget.Toast.LENGTH_SHORT).show()
                    },
                )
                activePack?.takeIf { !it.builtin }?.let { p ->
                    Divider()
                    SettingsRow(I18n.s(R.string.pet_uninstall), subtitle = p.name, icon = IrisIcons.Trash, onClick = {
                        pets.uninstall(p.id); refresh(); petError = null
                    }, titleColor = Iris.colors.danger)
                }
            }
            if (!a11y) {
                SettingsGroup {
                    SettingsRow(I18n.s(R.string.v31_fl_a11y), onClick = {
                        runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    })
                }
            }
            GroupFootnote(I18n.s(R.string.pet_credit))
        }
    }
}

/** 这个形象包到底有没有这个动作——没有就不摆那个按钮，免得按了跟待机一模一样。 */
private fun petHasAction(pack: com.iris.localai.pet.PetPack?, key: String): Boolean {
    if (pack == null) return false
    return when (key) {
        "idle" -> pack.idleClip != null
        "head" -> pack.hasType("touch_head") || pack.pools.containsKey("clicks")
        "sleep" -> pack.hasType("sleep") || pack.sleep.isNotEmpty()
        "happy" -> pack.hasType("happy")
        "sad" -> pack.hasType("sad")
        else -> false
    }
}

/** 形态切换：悬浮球 / 桌宠。两个都是同一个悬浮窗，只是里面放的东西不一样。 */
@Composable
private fun PetModeTabs(onPet: Boolean, onPick: (Boolean) -> Unit) {
    val c = Iris.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = IrisDimens.groupGutter)
            .clip(IrisRadius.largeShape)
            .background(c.surfaceVariant.copy(alpha = 0.55f))
            .padding(4.dp),
    ) {
        listOf(false to R.string.pet_mode_ball, true to R.string.pet_mode_pet).forEach { (v, label) ->
            val on = v == onPet
            Box(
                Modifier.weight(1f).clip(IrisRadius.pillShape)
                    .background(if (on) c.surface else c.surface.copy(alpha = 0f))
                    .clickable { onPick(v) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    I18n.s(label),
                    style = if (on) IrisType.label else IrisType.labelSmall,
                    color = if (on) c.accent else c.textSecondary,
                )
            }
        }
    }
}

/** 预览舞台：柔光底 + 地面投影 + 左上角形象名。桌宠按真实大小站在中间，所见即所得。 */
@Composable
private fun PetStage(
    pack: com.iris.localai.pet.PetPack?,
    l2d: com.iris.localai.pet.L2dModel?,
    sizeDp: Int,
    ballSizeDp: Int,
    asPet: Boolean,
    store: com.iris.localai.pet.PetStore,
    action: String,
    seq: Int,
) {
    val c = Iris.colors
    val holder = remember { arrayOfNulls<com.iris.localai.pet.PetFace>(1) }
    val persona = l2d?.name ?: pack?.name
    val den = androidx.compose.ui.platform.LocalDensity.current
    val shownDp = sizeDp.coerceIn(56, 140)
    Box(
        Modifier.fillMaxWidth().padding(horizontal = IrisDimens.groupGutter).height(212.dp)
            .clip(IrisRadius.largeShape)
            .background(
                Brush.verticalGradient(
                    listOf(c.surfaceVariant.copy(alpha = 0.75f), c.surface),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        // 背后的柔光，让形象不至于贴在灰底上
        Box(
            Modifier.size(180.dp).background(
                Brush.radialGradient(
                    listOf(c.accent.copy(alpha = 0.15f), c.accent.copy(alpha = 0f)),
                    radius = with(den) { 90.dp.toPx() },
                ),
                androidx.compose.foundation.shape.CircleShape,
            ),
        )
        if (!asPet) {
            // 悬浮球形态：舞台里就是那个圆点本身，大小跟着滑杆变
            Box(
                Modifier.size(ballSizeDp.dp).background(
                    Brush.verticalGradient(listOf(c.accent, c.accent.copy(alpha = 0.72f))),
                    androidx.compose.foundation.shape.CircleShape,
                ),
            )
        } else if (pack == null && l2d == null) {
            Text(I18n.s(R.string.pet_look), style = IrisType.caption, color = c.textTertiary)
        } else {
            // 地面投影：让人物有落地的感觉
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp).size(width = 92.dp, height = 14.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.10f), androidx.compose.ui.graphics.Color.Transparent),
                        ),
                        androidx.compose.foundation.shape.CircleShape,
                    ),
            )
            androidx.compose.runtime.key(l2d?.id ?: pack?.id) {
                AndroidView(
                    factory = { cc ->
                        val px = with(den) { shownDp.dp.toPx().toInt() }
                        val p: com.iris.localai.pet.PetFace = if (l2d != null) {
                            com.iris.localai.pet.L2dPlayer(cc).also { it.bind(l2d, px) }
                        } else {
                            com.iris.localai.pet.PetPlayer(cc, store).also { it.bind(pack!!, px) }
                        }
                        holder[0] = p
                        p as android.view.View
                    },
                    modifier = Modifier.size(shownDp.dp),
                )
            }
            // 左上角：形象名 + 「预览」小标签
            Row(
                Modifier.align(Alignment.TopStart).padding(IrisDimens.space12)
                    .clip(IrisRadius.pillShape).background(c.surface.copy(alpha = 0.72f))
                    .padding(horizontal = IrisDimens.space12, vertical = IrisDimens.space6),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(IrisDimens.space6),
            ) {
                Box(Modifier.size(6.dp).background(c.accent, androidx.compose.foundation.shape.CircleShape))
                Text(if (asPet) (persona ?: "") else I18n.s(R.string.pet_mode_ball), style = IrisType.labelSmall, color = c.textSecondary)
            }
            Box(
                Modifier.align(Alignment.TopEnd).padding(IrisDimens.space12)
                    .clip(IrisRadius.pillShape).background(c.accent.copy(alpha = 0.10f))
                    .padding(horizontal = IrisDimens.space8, vertical = IrisDimens.space4),
            ) { Text(I18n.s(R.string.pet_preview_tag), style = IrisType.labelSmall, color = c.accent) }
        }
    }
    // 试演：同一个播放器，直接演
    LaunchedEffect(seq, pack?.id, l2d?.id) {
        val p = holder[0] ?: return@LaunchedEffect
        when (action) {
            "head" -> { p.setSleeping(false); p.stroke() }
            "sleep" -> p.setSleeping(!p.isSleeping)
            "happy" -> { p.setSleeping(false); p.setBusy(true); p.setBusy(false) }
            "sad" -> { p.setSleeping(false); p.failed() }
            else -> p.setSleeping(false)
        }
    }
    DisposableEffect(pack?.id, l2d?.id) {
        onDispose {
            holder[0]?.release()
            holder[0] = null
        }
    }
}

@Composable
private fun PetTabs(sel: Int, onSelect: (Int) -> Unit) {
    val c = Iris.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = IrisDimens.groupGutter)
            .clip(IrisRadius.pillShape).background(c.surfaceVariant.copy(alpha = 0.6f)).padding(3.dp),
    ) {
        PET_TABS.forEachIndexed { i, id ->
            val on = i == sel
            Box(
                Modifier.weight(1f).clip(IrisRadius.pillShape)
                    .background(com.iris.localai.ui.motion.selectTint(if (on) c.accentContainer else c.surfaceVariant.copy(alpha = 0f)))
                    .clickable { onSelect(i) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    I18n.s(id), style = IrisType.labelSmall,
                    color = com.iris.localai.ui.motion.selectTint(if (on) c.onAccentContainer else c.textSecondary),
                )
            }
        }
    }
}

/** 形象段：已装的包 + 新增形象（导入 zip / AI 制作）+ 市场里按需下载。 */
@Composable
private fun PetLookTab(
    packs: List<com.iris.localai.pet.PetPack>,
    activeId: String?,
    petError: String?,
    l2dModels: List<com.iris.localai.pet.L2dModel>,
    l2dActiveId: String,
    onL2dPick: (com.iris.localai.pet.L2dModel) -> Unit,
    onL2dDelete: (com.iris.localai.pet.L2dModel) -> Unit,
    onL2dOff: () -> Unit,
    onL2dImport: () -> Unit,
    onPick: (com.iris.localai.pet.PetPack) -> Unit,
    onImport: () -> Unit,
    onAiMake: () -> Unit,
    onInstalled: (String) -> Unit,
    onError: (String) -> Unit,
    store: com.iris.localai.pet.PetStore,
) {
    val scope = rememberCoroutineScope()
    var l2dDel by remember { mutableStateOf<com.iris.localai.pet.L2dModel?>(null) }

    l2dDel?.let { target ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { l2dDel = null },
            title = { Text("删除「" + target.name + "」？") },
            text = { Text("模型文件会从手机里删掉，之后想用要重新导入压缩包。") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { onL2dDelete(target); l2dDel = null }) {
                    Text("删除", color = Iris.colors.danger)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { l2dDel = null }) { Text("取消") }
            },
        )
    }

    // ---- Live2D 模型（.moc3 + json + 贴图），和下面的帧包只能有一个生效
    SectionTitle("Live2D 模型")
    val diag = com.iris.localai.pet.L2dDebug.line
    if (diag.isNotBlank()) GroupFootnote("舞台自检：" + diag)
    SettingsGroup {
        l2dModels.forEachIndexed { i, m ->
            if (i > 0) Divider()
            SettingsRow(
                m.name,
                subtitle = "Live2D · " + m.dir.name,
                onClick = { onL2dPick(m) },
                trailing = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(IrisDimens.space12),
                    ) {
                        if (m.id == l2dActiveId) Text("使用中", style = IrisType.labelSmall, color = Iris.colors.accent)
                        Text(
                            "删除",
                            style = IrisType.labelSmall,
                            color = Iris.colors.danger,
                            modifier = Modifier.clickable { l2dDel = m },
                        )
                    }
                },
            )
        }
        if (l2dModels.isNotEmpty()) {
            if (l2dModels.isNotEmpty()) Divider()
            SettingsRow("用回图片宠物", subtitle = "关掉 Live2D，改用下面的帧包形象", onClick = onL2dOff)
            Divider()
        }
        SettingsRow(
            "导入 Live2D 模型",
            subtitle = "压缩包里要有 .model3.json、.moc3 和贴图；PSD、分层图会自动跳过",
            icon = IrisIcons.Folder,
            onClick = onL2dImport,
        )
    }
    GroupFootnote("模型只存在手机本地，不会上传；用官方 Live2D 运行时播放，个人使用免费。")

    SettingsGroup {
        packs.forEachIndexed { i, p ->
            if (i > 0) Divider()
            SettingsRow(
                p.name,
                subtitle = (p.attribution().ifBlank { I18n.s(R.string.pet_no_author) } + " · " +
                    I18n.s(R.string.pet_frame_count, p.allFrames().size)),
                subtitleMaxLines = 2,
                onClick = { onPick(p) },
                trailing = {
                    if (p.id == activeId) Text(I18n.s(R.string.pet_current), style = IrisType.labelSmall, color = Iris.colors.accent)
                },
            )
        }
        if (petError != null) {
            Divider()
            SettingsRow("⚠️ $petError", subtitle = null, onClick = {})
        }
    }
    GroupFootnote(I18n.s(R.string.pet_base_note))

    SectionTitle(I18n.s(R.string.pet_add))
    SettingsGroup {
        SettingsRow(I18n.s(R.string.pet_import), subtitle = I18n.s(R.string.pet_import_sub), icon = IrisIcons.Folder, onClick = onImport)
        Divider()
        SettingsRow(I18n.s(R.string.pet_ai_make), subtitle = I18n.s(R.string.pet_ai_make_sub), icon = IrisIcons.Spark, onClick = onAiMake)
    }
    GroupFootnote(I18n.s(R.string.pet_ai_note))

    // ---- 市场：完整动作包按需下载
    var entries by remember { mutableStateOf<List<PetMarket.Entry>?>(null) }
    var loading by remember { mutableStateOf(false) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    SectionTitle(I18n.s(R.string.pet_more_pets))
    LaunchedEffect(reload) {
        loading = true
        entries = runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PetMarket.parse(PetMarket.fetchIndex()) }
        }.getOrElse { emptyList() }
        loading = false
    }
    SettingsGroup {
        when {
            loading -> SettingsRow(I18n.s(R.string.pet_market_loading), subtitle = null, onClick = {})
            entries.isNullOrEmpty() -> SettingsRow(
                I18n.s(R.string.pet_market_empty),
                subtitle = I18n.s(R.string.pet_market_fail),
                icon = IrisIcons.Globe,
                onClick = { reload++ },
            )
            else -> entries!!.forEachIndexed { i, e ->
                if (i > 0) Divider()
                val installed = packs.any { it.id == e.id }
                SettingsRow(
                    e.name,
                    subtitle = listOfNotNull(
                        e.desc.ifBlank { null },
                        e.sizeMb.takeIf { it.isNotBlank() }?.let { "$it MB" },
                        if (e.frames > 0) I18n.s(R.string.pet_frame_count, e.frames) else null,
                    ).joinToString(" · ").ifBlank { null },
                    icon = IrisIcons.Download,
                    onClick = {
                        if (installed || busyId != null) return@SettingsRow
                        busyId = e.id
                        scope.launch {
                            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching { store.install(PetMarket.download(e.zip)).getOrThrow() }
                            }
                            busyId = null
                            r.fold(
                                onSuccess = { p -> store.activeId = p.id; onInstalled(p.name) },
                                onFailure = { err -> onError(err.message ?: "下载失败") },
                            )
                        }
                    },
                    trailing = {
                        Text(
                            when {
                                installed -> I18n.s(R.string.pet_current)
                                busyId == e.id -> I18n.s(R.string.pet_downloading)
                                else -> I18n.s(R.string.pet_download)
                            },
                            style = IrisType.secondary,
                            color = if (installed) Iris.colors.accent else Iris.colors.textSecondary,
                        )
                    },
                )
            }
        }
    }
    GroupFootnote(I18n.s(R.string.pet_more_pets_sub))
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
