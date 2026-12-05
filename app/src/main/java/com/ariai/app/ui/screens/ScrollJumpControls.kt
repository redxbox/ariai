package com.ariai.app.ui.screens

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.ariai.app.ui.theme.AriCard
import com.ariai.app.ui.theme.AriInk
import com.ariai.app.ui.theme.AriLine
import com.ariai.app.util.tx

/**
 * Up/down jump controls for the chat list. While the user scrolls they fade in at the
 * middle of the right edge (faint); when the scroll stops they glide to the bottom-right
 * corner and become solid. They are hidden when there is nothing to scroll.
 */
@Composable
internal fun BoxScope.ScrollJumpControls(
    listState: LazyListState,
    onTop: () -> Unit,
    onLatest: () -> Unit
) {
    val scrollable = listState.canScrollBackward || listState.canScrollForward
    val scrolling = listState.isScrollInProgress
    val alpha by animateFloatAsState(
        targetValue = when {
            !scrollable -> 0f
            scrolling -> 0.35f
            else -> 1f
        },
        animationSpec = tween(220),
        label = "scroll-jump-alpha"
    )
    if (!scrollable) return
    androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.matchParentSize()) {
        val centerY = maxHeight / 2 - 40.dp
        val cornerY = maxHeight - 132.dp
        val y by animateDpAsState(
            targetValue = if (scrolling) centerY else cornerY,
            animationSpec = tween(320),
            label = "scroll-jump-y"
        )
        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 12.dp)
                .offset(y = y)
                .alpha(alpha)
                .testTag("chat-scroll-controls"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ScrollJumpButton(Icons.Default.KeyboardArrowUp, tx("Scroll to top"), onTop)
            ScrollJumpButton(Icons.Default.KeyboardArrowDown, tx("Scroll to latest"), onLatest)
        }
    }
}

@Composable
private fun ScrollJumpButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.size(36.dp).shadow(2.dp, CircleShape).testTag("chat-scroll-jump-${label.hashCode()}"),
        shape = CircleShape,
        color = AriCard,
        border = BorderStroke(0.75.dp, AriLine.copy(alpha = 0.8f))
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = AriInk, modifier = Modifier.size(20.dp))
        }
    }
}
