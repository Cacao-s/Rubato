package com.ruru.rubato.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource

/** 字級放大到這個倍率以上，並排的按鈕改成疊起來 */
const val LARGE_TYPE = 1.15f

private inline fun sounding(crossinline onClick: () -> Unit): () -> Unit = {
    UiSound.button()
    onClick()
}

@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.Button(sounding(onClick), modifier, enabled, content = content)

@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) = androidx.compose.material3.OutlinedButton(sounding(onClick), modifier, enabled, colors = colors, contentPadding = contentPadding, content = content)

@Composable
fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    androidx.compose.material3.TextButton(sounding(onClick), modifier, enabled, content = content)

@Composable
fun IconButton(@DrawableRes icon: Int, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    OutlinedIconButton(
        sounding(onClick),
        modifier,
        colors = IconButtonDefaults.outlinedIconButtonColors(contentColor = ButtonDefaults.outlinedButtonColors().contentColor),
        border = ButtonDefaults.outlinedButtonBorder(),
    ) { Icon(painterResource(icon), contentDescription = label) }
