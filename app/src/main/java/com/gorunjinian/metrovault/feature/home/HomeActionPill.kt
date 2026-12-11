package com.gorunjinian.metrovault.feature.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.gorunjinian.metrovault.R

/** Height of [HomeActionPill] at the default font size. */
internal val HomeActionPillHeight = 64.dp

/** Home's action in a floating pill: add a wallet. The label sits under its icon. */
@Composable
internal fun HomeActionPill(
    onAdd: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 6.dp
    ) {
        PillAction(icon = R.drawable.ic_add, label = "Add", onClick = onAdd)
    }
}

/** The pill's button. The label names it, so the icon has no description of its own. */
@Composable
private fun PillAction(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    val color = LocalContentColor.current
    Column(
        modifier = Modifier
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = HomeActionPillHeight)
            .widthIn(min = 88.dp)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = color
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(text = label, style = MaterialTheme.typography.labelMedium, color = color)
    }
}
