package im.onecloud.onesdk.sample

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import im.onecloud.onesdk.chat.ChatChannel
import im.onecloud.onesdk.chat.ui.ChatColors
import im.onecloud.onesdk.chat.ui.ChatConversationScreen
import im.onecloud.onesdk.chat.ui.ChatScale
import kotlin.math.roundToInt

enum class Brightness(val label: Int) { SYSTEM(R.string.system), LIGHT(R.string.light), DARK(R.string.dark) }

/** 디자인 탭에서 고른 모양. 모든 화면이 이 값을 쓴다 */
class Design {
    var accent by mutableStateOf(ACCENTS.first())
    var brightness by mutableStateOf(Brightness.SYSTEM)
    var corner by mutableIntStateOf(8)
    var text by mutableIntStateOf(14)

    fun colors(dark: Boolean): ChatColors = (if (dark) ChatColors.Dark else ChatColors.Light).withAccent(accent)

    val scale: ChatScale
        get() = ChatScale(
            textXs = (text * 12 / 14f).sp, textSm = (text * 13 / 14f).sp, textMd = text.sp, textLg = (text * 16 / 14f).sp,
            radiusSm = (corner * 0.75f).dp, radiusMd = corner.dp, radiusLg = (corner * 1.5f).dp,
        )

    val code: String
        get() = """
            val dark = isSystemInDarkTheme()
            ChatTheme(
                colors = (if (dark) ChatColors.Dark else ChatColors.Light)
                    .withAccent(Color(0xFF${hex(accent).drop(1)})),
                scale = ChatScale(textMd = $text.sp, radiusMd = $corner.dp),
            ) {
                ChatMessengerScreen(chat)
            }
        """.trimIndent()

    companion object {
        val ACCENTS = listOf(0xFF4F46E5, 0xFF1B74F2, 0xFF0B7A5B, 0xFFE11D48, 0xFFF59E0B, 0xFF171717).map { Color(it) }
    }
}

internal fun hex(c: Color) = "#%06X".format(c.toArgb() and 0xFFFFFF)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesignScreen(design: Design, session: Session, colors: ChatColors, insets: WindowInsets, signOut: () -> Unit) {
    var lobby by remember(session) { mutableStateOf<ChatChannel?>(null) }
    LaunchedEffect(session) { session.client.channel(session.lobbyId) { c, _ -> lobby = c } }
    val context = LocalContext.current
    val shape = RoundedCornerShape(design.corner.dp)
    Column(
        Modifier.fillMaxSize().background(colors.canvas).windowInsetsPadding(insets).verticalScroll(rememberScrollState()).padding(16.dp),
        Arrangement.spacedBy(16.dp),
    ) {
        Column {
            Text(stringResource(R.string.design), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.design_hint), color = colors.text3)
        }

        Part(stringResource(R.string.accent)) {
            FlowRow {
                for (c in Design.ACCENTS) {
                    val label = stringResource(R.string.accent_n, hex(c))
                    val on = design.accent == c
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).selectable(on, role = Role.RadioButton) { design.accent = c }.semantics { contentDescription = label },
                        Alignment.Center,
                    ) {
                        Box(Modifier.size(38.dp).border(2.dp, if (on) colors.text else Color.Transparent, CircleShape).padding(5.dp).background(c, CircleShape).border(1.dp, colors.borderStrong, CircleShape))
                    }
                }
            }
        }
        Part(stringResource(R.string.brightness)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Brightness.entries.forEachIndexed { i, b ->
                    SegmentedButton(design.brightness == b, { design.brightness = b }, SegmentedButtonDefaults.itemShape(i, Brightness.entries.size)) { Text(stringResource(b.label), maxLines = 1) }
                }
            }
        }
        Part(stringResource(R.string.corners, design.corner)) {
            Slider(design.corner.toFloat(), { design.corner = it.roundToInt() }, valueRange = 0f..20f)
        }
        Part(stringResource(R.string.text_size, design.text)) {
            Slider(design.text.toFloat(), { design.text = it.roundToInt() }, valueRange = 12f..20f)
        }
        Part(stringResource(R.string.preview)) {
            Box(Modifier.fillMaxWidth().height(440.dp).clip(shape).border(1.dp, colors.border, shape).padding(1.dp)) {
                lobby?.let { ChatConversationScreen(session.client, it, insets = WindowInsets(0)) }
            }
        }
        Part(stringResource(R.string.colors)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((name, c) in named(colors)) {
                    Column(Modifier.width(100.dp)) {
                        Box(Modifier.fillMaxWidth().height(36.dp).border(1.dp, colors.border, shape).background(c, shape))
                        Text(name, fontSize = 12.sp, lineHeight = 16.sp)
                        Text(hex(c), color = colors.text3, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                }
            }
        }
        Part(stringResource(R.string.code)) {
            Text(
                design.code,
                Modifier.fillMaxWidth().clip(shape).background(colors.surface2).border(1.dp, colors.border, shape).horizontalScroll(rememberScrollState()).padding(12.dp),
                fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp,
            )
            OutlinedButton({
                val board = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                board.setPrimaryClip(ClipData.newPlainText("ChatTheme", design.code))
            }) { Text(stringResource(R.string.copy)) }
        }
        OutlinedButton(signOut, Modifier.fillMaxWidth()) { Text("${stringResource(R.string.sign_out)} · ${session.name}", color = colors.danger) }
    }
}

@Composable
private fun Part(title: String, content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(title, Modifier.semantics { heading() }, fontWeight = FontWeight.SemiBold)
    content()
}

private fun named(c: ChatColors) = listOf(
    "canvas" to c.canvas, "surface" to c.surface, "surface2" to c.surface2, "surface3" to c.surface3,
    "border" to c.border, "borderStrong" to c.borderStrong, "text" to c.text, "text2" to c.text2, "text3" to c.text3,
    "accent" to c.accent, "accentHover" to c.accentHover, "accentText" to c.accentText, "accentSoft" to c.accentSoft, "onAccent" to c.onAccent,
    "success" to c.success, "warning" to c.warning, "danger" to c.danger, "dangerSoft" to c.dangerSoft,
)
