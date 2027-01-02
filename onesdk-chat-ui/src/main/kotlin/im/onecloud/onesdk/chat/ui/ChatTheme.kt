package im.onecloud.onesdk.chat.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 화면 키트의 색. 이름은 웹 키트의 색 이름과 같다 (surface-2 → surface2) */
@Immutable
public data class ChatColors(
    val canvas: Color,
    val surface: Color,
    val surface2: Color,
    val surface3: Color,
    val hover: Color,
    val active: Color,
    val border: Color,
    val borderStrong: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val accent: Color,
    val accentHover: Color,
    val accentText: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val onDanger: Color,
    val dangerSoft: Color,
) {
    /**
     * 강조색 하나로 함께 쓰는 색을 모두 맞춘다 — 누른 색 · 글자로 쓰는 강조색 · 옅은 바탕 · 강조색 위의 글자.
     * 글자가 잘 보이는 밝기(대비 4.5 이상)가 될 때까지 글자 색을 옮긴다.
     */
    public fun withAccent(accent: Color): ChatColors {
        val dark = canvas.luminance() < 0.5f
        val soft = accent.mix(surface, if (dark) 0.7f else 0.9f)
        var text = accent
        var step = 0
        while (step < 20 && minOf(contrast(text, soft), contrast(text, canvas), contrast(text, surface2)) < READABLE) {
            step++
            text = accent.mix(if (dark) Color.White else Color.Black, step / 20f)
        }
        return copy(
            accent = accent, accentHover = accent.mix(Color.Black, 0.12f), accentText = text, accentSoft = soft,
            onAccent = if (contrast(Color.White, accent) >= READABLE) Color.White else listOf(Color.White, Color.Black).maxBy { contrast(it, accent) },
        )
    }

    public companion object {
        public val Light: ChatColors = ChatColors(
            canvas = Color(0xFFFCFCFC), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFF7F7F7), surface3 = Color(0xFFEFEFEF),
            hover = Color(0xFFF2F2F2), active = Color(0xFFEDEDED), border = Color(0xFFE6E6E6), borderStrong = Color(0xFFD4D4D4),
            text = Color(0xFF171717), text2 = Color(0xFF404040), text3 = Color(0xFF626262),
            accent = Color(0xFF4F46E5), accentHover = Color(0xFF4338CA), accentText = Color(0xFF4F46E5), accentSoft = Color(0xFFEEF2FF), onAccent = Color(0xFFFFFFFF),
            success = Color(0xFF067647), warning = Color(0xFFB54708), danger = Color(0xFFD92D20), onDanger = Color(0xFFFFFFFF), dangerSoft = Color(0xFFFEF3F2),
        )
        public val Dark: ChatColors = ChatColors(
            canvas = Color(0xFF121212), surface = Color(0xFF171717), surface2 = Color(0xFF1C1C1C), surface3 = Color(0xFF262626),
            hover = Color(0xFF222222), active = Color(0xFF282828), border = Color(0xFF2E2E2E), borderStrong = Color(0xFF3E3E3E),
            text = Color(0xFFEDEDED), text2 = Color(0xFFCFCFCF), text3 = Color(0xFFA0A0A0),
            accent = Color(0xFF4F46E5), accentHover = Color(0xFF4338CA), accentText = Color(0xFFA5B4FC), accentSoft = Color(0xFF232245), onAccent = Color(0xFFFFFFFF),
            success = Color(0xFF47CD89), warning = Color(0xFFFDB022), danger = Color(0xFFD92D20), onDanger = Color(0xFFFFFFFF), dangerSoft = Color(0xFF3A1A17),
        )
    }
}

/** 작은 글자가 잘 보이는 밝기 차이 (WCAG AA) */
internal const val READABLE = 4.5f

internal fun contrast(a: Color, b: Color): Float {
    val (x, y) = listOf(a.luminance(), b.luminance()).sortedDescending()
    return (x + 0.05f) / (y + 0.05f)
}

private fun Color.mix(other: Color, part: Float) =
    Color(red + (other.red - red) * part, green + (other.green - green) * part, blue + (other.blue - blue) * part)

/** 글자 크기 · 간격 · 모서리. font 가 null 이면 기기의 글꼴 */
@Immutable
public data class ChatScale(
    val textXs: TextUnit = 12.sp,
    val textSm: TextUnit = 13.sp,
    val textMd: TextUnit = 14.sp,
    val textLg: TextUnit = 16.sp,
    val space1: Dp = 4.dp,
    val space2: Dp = 8.dp,
    val space3: Dp = 12.dp,
    val space4: Dp = 16.dp,
    val space6: Dp = 24.dp,
    val radiusSm: Dp = 6.dp,
    val radiusMd: Dp = 8.dp,
    val radiusLg: Dp = 12.dp,
    val radiusFull: Dp = 999.dp,
    val font: FontFamily? = null,
)

/** 사진을 그리는 자리. 앱이 쓰는 이미지 라이브러리를 넣는다. 주소는 늘 http(s) 다 */
public typealias ChatImage = @Composable (url: String, modifier: Modifier) -> Unit

/** null 이면 기기의 밝기에 맞춘 기본 색 */
public val LocalChatColors: ProvidableCompositionLocal<ChatColors?> = staticCompositionLocalOf { null }
public val LocalChatScale: ProvidableCompositionLocal<ChatScale> = staticCompositionLocalOf { ChatScale() }

/** 넣지 않으면 사람은 이름 첫 글자로 보이고, 붙은 사진은 키트가 직접 그린다 */
public val LocalChatImage: ProvidableCompositionLocal<ChatImage?> = staticCompositionLocalOf { null }

/**
 * 화면 키트의 모양을 앱에 맞춘다. 화면을 이것으로 감싼다. 감싸지 않으면 기본 모양이다.
 * 강조색만 바꾸려면 `ChatColors.Light.withAccent(색)` 을 넣는다.
 */
@Composable
public fun ChatTheme(
    dark: Boolean = isSystemInDarkTheme(),
    colors: ChatColors = if (dark) ChatColors.Dark else ChatColors.Light,
    scale: ChatScale = LocalChatScale.current,
    image: ChatImage? = LocalChatImage.current,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalChatColors provides colors, LocalChatScale provides scale, LocalChatImage provides image, content = content)
}

internal val colors: ChatColors
    @Composable get() = LocalChatColors.current ?: if (isSystemInDarkTheme()) ChatColors.Dark else ChatColors.Light

internal val scale: ChatScale
    @Composable get() = LocalChatScale.current

/** Material 부품(대화상자 · 메뉴 · 글자)도 같은 색을 쓰게 한다 */
@Composable
internal fun Themed(content: @Composable () -> Unit) {
    val c = colors
    val base = if (c.canvas.luminance() < 0.5f) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = base.copy(
            primary = c.accent, onPrimary = c.onAccent, background = c.canvas, onBackground = c.text, surface = c.surface, onSurface = c.text,
            surfaceVariant = c.surface2, onSurfaceVariant = c.text2, surfaceContainer = c.surface, surfaceContainerHigh = c.surface,
            outline = c.borderStrong, outlineVariant = c.border, error = c.danger, onError = c.onDanger, surfaceTint = Color.Transparent,
        ),
    ) {
        CompositionLocalProvider(
            LocalContentColor provides c.text,
            LocalTextStyle provides TextStyle(color = c.text, fontSize = scale.textMd, lineHeight = scale.textMd * 1.5f, fontFamily = scale.font),
            content = content,
        )
    }
}
