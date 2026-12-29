package io.github.sevgjan.prayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightModal
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp
import kotlinx.coroutines.CompletableDeferred

/** The full-screen alert: the time, the prayer and the place, over whichever screen is open. */
class AlertModal(private val alert: ActiveAlert, private val onClose: () -> Unit) : LightModal {
    private val dismissed = CompletableDeferred<Unit>()

    override val onExpired: () -> Unit = onClose

    override fun dismiss() {
        onClose()
        dismissed.complete(Unit)
    }

    override suspend fun awaitDismiss() = dismissed.await()

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        LightTheme(colors = themeColors) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background)
                    .pointerInput(Unit) {}, // keeps taps from reaching the screen underneath
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                val line = Modifier.fillMaxWidth().padding(horizontal = 1f.gridUnitsAsDp())
                Spacer(Modifier.weight(1f))
                LightText(text = alert.time, variant = LightTextVariant.Title, align = TextAlign.Center, modifier = line)
                LightText(
                    text = alert.title,
                    variant = LightTextVariant.Heading,
                    align = TextAlign.Center,
                    modifier = line.padding(top = 0.5f.gridUnitsAsDp()),
                )
                LightText(
                    text = alert.text,
                    variant = LightTextVariant.Paragraph,
                    align = TextAlign.Center,
                    lighten = true,
                    modifier = line.padding(top = 0.4f.gridUnitsAsDp()),
                )
                Spacer(Modifier.weight(1f))
                LightBottomBar(listOf(LightBarButton.Text(text = "CLOSE", onClick = ::dismiss)))
            }
        }
    }
}
