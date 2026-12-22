package com.ruru.rubato.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource

/** 狀態裡存字串資源與參數，畫面顯示時才依目前語言翻譯（D-27） */
@Immutable
class UiText(@StringRes val id: Int, vararg val args: Any) {
    @Composable
    fun text(): String = stringResource(id, *args)
}
