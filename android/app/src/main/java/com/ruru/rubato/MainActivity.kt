package com.ruru.rubato

import android.media.AudioManager
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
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
        vm = ViewModelProvider(this)[AppViewModel::class.java]
        setContent {
            RubatoTheme {
                RubatoApp(vm)
            }
        }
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
