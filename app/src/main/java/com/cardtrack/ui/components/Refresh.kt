package com.cardtrack.ui.components

import android.widget.Toast
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.cardtrack.CardTrackApp
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pull down to read any new bank SMS. Used by every tab, so refreshing behaves the same everywhere;
 * the lists update by themselves once new transactions are saved.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Refreshable(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as CardTrackApp).container
    var pulled by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    PullToRefreshBox(
        isRefreshing = pulled,
        onRefresh = {
            pulled = true
            scope.launch {
                // The refresh itself runs app-wide, so it finishes even if the screen changes.
                val job = container.appScope.async { container.repository.refresh() }
                delay(600) // long enough that the spinner doesn't just flicker
                val found = job.await()
                pulled = false
                val text = when {
                    found == 1 -> "1 new transaction"
                    found > 1 -> "$found new transactions"
                    else -> "Up to date"
                }
                Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
            }
        },
        modifier = modifier.fillMaxSize(),
        content = content,
    )
}
