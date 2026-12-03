package com.zt.volte5g

import android.app.Dialog
import android.content.Intent
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.graphics.Typeface
import android.view.LayoutInflater
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.zt.volte5g.databinding.DialogHelpBinding

/**
 * 「使用说明」弹窗：分两页（上手准备 / 故障排查），关键路径用高亮与等宽字体标出。
 *
 * 原来的单页长文本在手机上要滚动很久，且“系统更新后怎么办”埋在最后一条，
 * 恰恰是出问题时最需要的那条。
 */
object HelpDialog {

    fun show(activity: MainActivity, onOpenNetworkSettings: () -> Unit, onOpenShizuku: () -> Unit) {
        val binding = DialogHelpBinding.inflate(LayoutInflater.from(activity))
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.tips_title)
            .setView(binding.root)
            .setPositiveButton(R.string.ok, null)
            .setNeutralButton(R.string.goto_network_settings) { _, _ -> onOpenNetworkSettings() }
            .create()

        fun render(page: Int) {
            binding.helpBody.text = when (page) {
                0 -> setupText(activity)
                else -> troubleshootText(activity)
            }
            binding.btnHelpShizuku.isVisible = page == 1
            binding.btnHelpShizuku.setOnClickListener { onOpenShizuku() }
        }

        binding.helpTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = render(tab.position)
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        render(0)
        dialog.show()
    }

    /** 第 1 页：前提与操作步骤 */
    private fun setupText(activity: MainActivity): CharSequence {
        val sb = SpannableStringBuilder()
        sb.append(section("前提"))
        sb.appendLine()
        sb.appendHighlighted(activity, "Shizuku 13.6+", R.color.status_warn_bg)
        sb.append(" 已安装并通过无线调试启动；无需 Root。")
        sb.appendLine().appendLine()
        sb.append(section("步骤"))
        sb.appendLine()
        sb.append("1. 选择作用范围（")
        sb.appendMono(activity, "全部 SIM")
        sb.append(" 或单张卡，每张卡各自保存配置）")
        sb.appendLine()
        sb.append("2. 按需开关通话/网络功能")
        sb.appendLine()
        sb.append("3. 点底部 ")
        sb.appendHighlighted(activity, "应用配置", R.color.status_ok_bg)
        sb.append("，等待真实回执")
        sb.appendLine()
        sb.append("4. 开关一次飞行模式，让系统重新读取配置")
        sb.appendLine().appendLine()
        sb.append(section("生效到哪里看"))
        sb.appendLine()
        sb.append("设置 → 网络和互联网 → SIM 卡，确认 VoLTE / 5G 开关是否出现。")
        sb.appendLine()
        sb.append(activity.getString(R.string.help_ims_note))
        return sb
    }

    /** 第 2 页：出问题时按顺序排查 */
    private fun troubleshootText(activity: MainActivity): CharSequence {
        val sb = SpannableStringBuilder()
        sb.append(section("系统更新后失效"))
        sb.appendLine()
        sb.append("覆写多为非持久化，OTA 后会丢失。在 Shizuku 中停用服务 → 重新启动并授权 → 重新应用。")
        sb.appendLine().appendLine()
        sb.append(section("5G 开了但不注册"))
        sb.appendLine()
        sb.append("把「5G 组网模式」切为 ")
        sb.appendHighlighted(activity, "仅 SA", R.color.status_warn_bg)
        sb.append("，应用后重启一次。")
        sb.appendLine().appendLine()
        sb.append(section("VoLTE 打了电话就断"))
        sb.appendLine()
        sb.append("确认运营商已为这张卡开通 VoLTE；本应用只放开开关，不会替你开通业务。")
        sb.appendLine().appendLine()
        sb.append(section("想彻底撤销"))
        sb.appendLine()
        sb.append("高级功能 → 恢复默认配置。只把开关关掉不会丢弃已经写入的其他键。")
        sb.appendLine().appendLine()
        sb.append(section("抓日志"))
        sb.appendLine()
        sb.append("adb logcat -s Volte5G ；也可在高级功能里用「诊断信息」一键复制。")
        return sb
    }

    private fun section(title: String) = SpannableStringBuilder().also {
        val start = it.length
        it.append(title)
        it.setSpan(StyleSpan(Typeface.BOLD), start, it.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun SpannableStringBuilder.appendLine(): SpannableStringBuilder = append('\n')

    private fun SpannableStringBuilder.appendMono(activity: MainActivity, text: String): SpannableStringBuilder {
        val start = length
        append(text)
        setSpan(
            TypefaceSpan("monospace"), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return this
    }

    private fun SpannableStringBuilder.appendHighlighted(
        activity: MainActivity,
        text: String,
        colorRes: Int,
    ): SpannableStringBuilder {
        val start = length
        append(text)
        setSpan(
            BackgroundColorSpan(ContextCompat.getColor(activity, colorRes)),
            start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return this
    }
}
