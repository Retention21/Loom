package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.ui.components.LoomButton
import com.example.ui.components.LoomSlider
import com.example.ui.components.LoomSwitch
import com.example.ui.components.LoomText
import com.example.ui.components.RichMarkdownContent
import com.example.ui.theme.PocketLmTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

import com.example.data.model.SweepRevealStyle

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Loom", appName)
  }

  @Test
  fun `rich markdown and sweep reveal styles render cleanly on Compose Foundation`() {
    composeTestRule.setContent {
      PocketLmTheme {
        Column {
          RichMarkdownContent(
            markdown = """
              # Heading
              Paragraph with **bold**, `code`, and streaming words wrapping cleanly.
              - Bullet one
              - Bullet two
              > Quote line
              ```kotlin
              val ok = true
              ```
            """.trimIndent(),
            isStreamingRow = true,
            enableSweep = true,
            sweepRevealStyle = SweepRevealStyle.SLIDING_CURTAIN,
            sweepDurationMs = 200,
            sweepEdgeSoftness = 0.24f,
            sweepShimmerIntensity = 0.65f,
            sweepBlurRadiusDp = 3.5f,
            sweepInactiveOpacity = 0.0f,
          )
          RichMarkdownContent(
            markdown = "Directional shimmer preview line.",
            isStreamingRow = true,
            enableSweep = true,
            sweepRevealStyle = SweepRevealStyle.SHIMMER_GRADIENT,
            sweepDurationMs = 220,
            sweepEdgeSoftness = 0.30f,
            sweepShimmerIntensity = 0.80f,
            sweepBlurRadiusDp = 0f,
            sweepInactiveOpacity = 0.1f,
          )
          LoomSwitch(checked = true, onCheckedChange = {})
          LoomSlider(value = 0.5f, onValueChange = {}, valueRange = 0f..1f)
          LoomButton(onClick = {}) {
            LoomText("Verify")
          }
        }
      }
    }
    composeTestRule.waitForIdle()
  }
}

