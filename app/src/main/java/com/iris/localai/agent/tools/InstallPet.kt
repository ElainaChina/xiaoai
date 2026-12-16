package com.iris.localai.agent.tools

import com.iris.localai.R
import com.iris.localai.agent.core.Args
import com.iris.localai.I18n
import com.iris.localai.pet.PetInstall
import kotlinx.serialization.json.JsonObject

/**
 * 1.0.2-xiaoai：「让 AI 做一只宠物」的落地点。
 *
 * 模型在工作区里做好一个宠物包文件夹（pack.json + 序列帧），调这个工具装进桌宠，
 * 然后桌宠立刻换成新形象。也可以直接给一个 zip 的路径。
 */
object InstallPetTool : AgentTool {
    override val name = "install_pet"
    override val label = "安装桌宠"
    override val description = "把工作区里的宠物包（文件夹或 zip）装成桌宠"
    override val promptLine = "install_pet(path): install a pet pack (folder with pack.json, or a .zip) as the desk pet"
    override val risk = ToolRisk.WRITE
    override val group = ToolGroup.OTHER

    override fun run(args: JsonObject, env: ToolEnv): ToolResult {
        val path = requirePath(args)
        val store = PetInstall.store ?: return ToolResult(false, "Error: pet store unavailable", "桌宠不可用")
        val f = env.sandbox.resolve(path)
        if (!f.exists()) return notFound(path, env)
        val r = if (f.isDirectory) store.installDir(f) else store.install(f.readBytes())
        return r.fold(
            onSuccess = { p ->
                store.activeId = p.id
                store.setEnabled(true)
                PetInstall.onInstalled?.invoke()
                ToolResult(true, I18n.s(R.string.pet_tool_ok, p.name, p.states.values.sumOf { it.size }), I18n.s(R.string.pet_tool_done, p.name))
            },
            onFailure = { e -> ToolResult(false, "Error: ${e.message}", (e.message ?: "安装失败").take(40)) },
        )
    }

    private fun requirePath(args: JsonObject): String =
        Args.str(args, "path", "dir", "folder", "file")?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("缺少 path")
}
