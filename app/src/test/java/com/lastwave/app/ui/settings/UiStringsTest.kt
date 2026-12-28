package com.lastwave.app.ui.settings

import android.app.Application
import android.content.res.Configuration
import android.view.View
import com.google.common.truth.Truth.assertThat
import com.lastwave.app.R
import java.util.Locale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en")
class UiStringsTest {
    private fun context(tag: String) = RuntimeEnvironment.getApplication().let { base ->
        val config = Configuration(base.resources.configuration)
        config.setLocale(Locale.forLanguageTag(tag))
        base.createConfigurationContext(config)
    }

    @Test fun mistHasItsOwnAppIdentityAndAdaptiveIcon() {
        val app = RuntimeEnvironment.getApplication()
        assertThat(app.packageName).isEqualTo("com.pratikyelwande.mist")
        assertThat(app.applicationInfo.loadLabel(app.packageManager).toString()).isEqualTo("Mist")
        assertThat(app.getDrawable(R.mipmap.ic_launcher))
            .isInstanceOf(android.graphics.drawable.AdaptiveIconDrawable::class.java)
        for (tag in listOf("en", "fr", "hi", "mr", "zh-CN")) {
            assertThat(context(tag).getString(R.string.set_about_title)).isEqualTo("Mist")
        }
    }

    @Test fun quickActionsUseSelectedLanguage() {
        assertThat(context("en").getString(R.string.common_quick_actions)).isEqualTo("Quick Actions")
        assertThat(context("zh-CN").getString(R.string.common_quick_actions)).isEqualTo("快捷操作")
    }

    @Test fun arabicTextUsesRtlDirection() {
        val arabic = context("ar")
        assertThat(arabic.getString(R.string.common_quick_actions)).isEqualTo("إجراءات سريعة")
        assertThat(arabic.resources.configuration.layoutDirection).isEqualTo(View.LAYOUT_DIRECTION_RTL)
    }

    @Test fun translatedCountAcceptsBothArguments() {
        val label = context("zh-CN").getString(R.string.pl_artist_album_track_count, 2, "3首歌曲")
        assertThat(label).contains("2")
        assertThat(label).contains("3首歌曲")
        assertThat(label).doesNotContain("%")
    }
}
