package com.ruru.rubato

import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.MutableCreationExtras
import com.ruru.rubato.ui.AppViewModel
import com.ruru.rubato.ui.RubatoApp
import com.ruru.rubato.ui.RubatoTheme
import com.ruru.rubato.ui.Screen

class MainActivity : AppCompatActivity() {
    private lateinit var vm: AppViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 音量鍵調的是遊戲的聲音（USAGE_GAME 走 STREAM_MUSIC）
        volumeControlStream = AudioManager.STREAM_MUSIC
        val extras = MutableCreationExtras(defaultViewModelCreationExtras).apply { set(DEFAULT_ARGS_KEY, Bundle()) }
        vm = ViewModelProvider.create(viewModelStore, defaultViewModelProviderFactory, extras)[AppViewModel::class]
        if (savedInstanceState == null) openLevelFrom(intent)
        setContent {
            RubatoTheme {
                RubatoApp(vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openLevelFrom(intent)
    }

    /** 在別的 App 點關卡檔（.rubato）：進 S12 匯入（UQ-06） */
    private fun openLevelFrom(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) intent.data?.let(vm::onLevelFilePicked)
    }

    override fun onStop() {
        super.onStop()
        vm.onHostStopped()
    }

    override fun onPause() {
        super.onPause()
        // 切到背景就暫停（D-37）
        if (vm.screen == Screen.PLAY) vm.play?.onHostPaused()
    }
}
