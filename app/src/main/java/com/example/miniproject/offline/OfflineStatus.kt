package com.example.miniproject.offline

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.miniproject.ui.theme.MoneeBorder
import com.example.miniproject.ui.theme.MoneeInk
import com.example.miniproject.ui.theme.MoneeYellowSoft
import kotlinx.coroutines.delay

/** A small bar that tells the user about the connection and about changes waiting to sync. */
@Composable
fun OfflineStatus(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    remember { OfflineSync.init(context); true }   // safe to call many times

    val online by OfflineSync.isOnline.collectAsStateWithLifecycle()
    val pending by OfflineSync.pendingCount.collectAsStateWithLifecycle()
    val message by OfflineSync.message.collectAsStateWithLifecycle()

    LaunchedEffect(message) {
        if (message != null) {
            delay(4000)
            OfflineSync.clearMessage()
        }
    }

    val text: String? = when {
        !online -> "No internet. Showing records saved on your phone." +
                if (pending > 0) " $pending change(s) will sync when you're back online." else
                    " You can still add, edit and delete. Changes sync automatically."
        pending > 0 -> "Syncing $pending change(s)…"
        else -> message
    }

    if (text != null) {
        val shape = RoundedCornerShape(12.dp)
        Column(modifier) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(MoneeYellowSoft)
                    .border(1.dp, MoneeBorder, shape)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(text = text, fontSize = 12.sp, color = MoneeInk)
            }
        }
    }
}
