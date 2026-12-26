package com.ruru.rubato.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.stringResource

/** 狀態裡存字串資源與參數，畫面顯示時才依目前語言翻譯（D-27） */
@Immutable
class UiText(@StringRes val id: Int, vararg val args: Any) {
    @Composable
    fun text(): String {
        val values = ArrayList<Any>(args.size)
        for (arg in args) values += if (arg is UiText) arg.text() else arg
        return stringResource(id, *values.toTypedArray())
    }

    fun resolve(resources: Resources): String =
        resources.getString(id, *args.map { if (it is UiText) it.resolve(resources) else it }.toTypedArray())

    override fun equals(other: Any?) = other is UiText && id == other.id && args.contentEquals(other.args)

    override fun hashCode() = 31 * id + args.contentHashCode()
}
