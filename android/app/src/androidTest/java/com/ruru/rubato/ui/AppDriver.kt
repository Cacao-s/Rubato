package com.ruru.rubato.ui

import android.content.Intent
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.MainActivity
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.allocateDirectShorts
import com.ruru.rubato.play.PlayableSong
import com.ruru.rubato.prototype.DemoChart

class AppDriver(val scenario: ActivityScenario<MainActivity>, val vm: AppViewModel) {
    fun <T> onMain(body: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(body) }
        return result!!.getOrThrow()
    }

    fun waitUntil(what: String, seconds: Int = 15, condition: () -> Boolean) {
        val deadline = System.nanoTime() + seconds * 1_000_000_000L
        while (!onMain(condition)) {
            check(System.nanoTime() < deadline) { "等不到：$what（畫面 ${vm.screen}，訊息 ${vm.message?.text?.id}）" }
            Thread.sleep(50)
        }
    }

    fun string(@StringRes id: Int): String {
        var text = ""
        scenario.onActivity { text = it.getString(id) }
        return text
    }

    fun find(@StringRes id: Int): AccessibilityNodeInfo? {
        val text = string(id)
        fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.text?.toString() == text || node.contentDescription?.toString() == text) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let(::search)?.let { return it }
            return null
        }
        return instrumentation.uiAutomation.rootInActiveWindow?.let(::search)
    }

    fun waitFor(@StringRes id: Int): AccessibilityNodeInfo {
        val deadline = System.nanoTime() + 15_000_000_000L
        while (true) {
            find(id)?.let { return it }
            check(System.nanoTime() < deadline) { "畫面上等不到「${string(id)}」" }
            Thread.sleep(100)
        }
    }

    fun click(@StringRes id: Int) {
        var node: AccessibilityNodeInfo? = waitFor(id)
        while (node != null && !node.isClickable) node = node.parent
        check(node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) { "按不到「${string(id)}」" }
    }

    companion object {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        private const val SAMPLE_RATE = 48_000

        fun run(extras: Bundle = Bundle(), body: AppDriver.() -> Unit) {
            val intent = Intent(instrumentation.targetContext, MainActivity::class.java).putExtras(extras)
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                var vm: AppViewModel? = null
                scenario.onActivity { vm = ViewModelProvider(it)[AppViewModel::class.java] }
                val app = AppDriver(scenario, vm!!)
                app.waitUntil("清單") { app.vm.listLoaded }
                try {
                    app.body()
                } finally {
                    instrumentation.runOnMainSync {
                        app.vm.play?.quit()
                        if (app.vm.play != null) app.vm.exitPlay()
                        app.vm.editor?.discardAndLeave()
                    }
                }
            }
        }

        fun silentSong() = PlayableSong(
            title = "test", artist = null,
            pcm = DecodedPcm(SAMPLE_RATE, 0, allocateDirectShorts(SAMPLE_RATE * 35 * DecodedPcm.CHANNELS)),
            chart = DemoChart.build(), rangeStartMs = DemoChart.RANGE_START_MS, rangeEndMs = DemoChart.RANGE_END_MS, difficulty = 1,
        )
    }
}
