package com.torchons.app.ui.common

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow

/**
 * Title of a top app bar: always one line, ended by an ellipsis when it does not fit.
 *
 * A top app bar has the height of a single line. At a large system font scale (2.0), a title
 * allowed to wrap drew its second line outside the bar, cut off at the bottom. Every top bar
 * title of the app goes through this composable so that none can wrap again.
 */
@Composable
fun TopBarTitle(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    fontWeight: FontWeight? = null,
) {
    Text(
        text = text,
        modifier = modifier,
        style = style,
        fontWeight = fontWeight,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
