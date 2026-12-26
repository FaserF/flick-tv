package app.flick.tv.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GoogleTvHeaderControlsUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun nowPlayingPillDisplaysTitleAndDispatchesClicks() {
        var pillClicks = 0
        var castClicks = 0
        composeRule.setContent {
            HeaderNowPlayingPill(
                title = "Evening Jazz",
                isPlaying = true,
                onClick = { pillClicks += 1 },
                onCastClick = { castClicks += 1 },
            )
        }

        composeRule.onNodeWithText("Evening Jazz").assertIsDisplayed().performClick()
        composeRule.onNodeWithContentDescription("Cast to device").assertIsDisplayed().performClick()

        assertEquals(1, pillClicks)
        assertEquals(1, castClicks)
    }

    @Test
    fun minimalIconButtonExposesAccessibilityLabelAndHandlesClick() {
        var clicks = 0
        composeRule.setContent {
            MinimalIconButton(
                icon = Icons.Default.Search,
                desc = "Search Launcher",
                onClick = { clicks += 1 },
            )
        }

        composeRule.onNodeWithContentDescription("Search Launcher").assertIsDisplayed().performClick()
        assertEquals(1, clicks)
    }
}
