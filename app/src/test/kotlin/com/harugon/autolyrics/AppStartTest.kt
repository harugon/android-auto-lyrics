package com.harugon.autolyrics

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.harugon.autolyrics.core.lyrics.WidgetContent
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 実際のApplicationと依存関係を使った起動確認。 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class AppStartTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `権限なしで起動し、各画面を開ける`() {
        rule.onNodeWithText("通知へのアクセスを許可").assertExists()
        rule.onNodeWithText(if (BuildConfig.NAV_APP) "操作" else "歌詞").assertIsDisplayed()
        rule.onNodeWithText("設定").performClick()
        rule.onNodeWithText("許可されていません").assertIsDisplayed()
        rule.onNodeWithText("車載診断").performClick()
        rule.onNodeWithText("環境").assertExists()
        val content: WidgetContent = rule.activity.appContainer.widgetContent.value
        assertNull(content.lines)
        assertTrue(content.title == null)
    }
}
