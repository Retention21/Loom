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
  fun `rich markdown and sliding curtain render cleanly on Compose Foundation`() {
    composeTestRule.setContent {
      PocketLmTheme(
        uiFontSizeSp = 17f,
        uiLineSpacingMultiplier = 1.75f,
      ) {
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
            sweepDurationMs = 175,
            sweepInactiveOpacity = 0.0f,
            chatFontSizeSp = 18f,
            chatLineSpacingMultiplier = 1.65f,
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

