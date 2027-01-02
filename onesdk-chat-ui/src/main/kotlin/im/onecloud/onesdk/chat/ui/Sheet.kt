package im.onecloud.onesdk.chat.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** 취소할 수 있는 창 하나. ok 를 넣으면 취소 옆에 보인다 */
@Composable
internal fun Sheet(title: String, close: () -> Unit, ok: @Composable () -> Unit = {}, content: @Composable () -> Unit) = AlertDialog(
    onDismissRequest = close,
    containerColor = colors.surface,
    tonalElevation = 0.dp,
    shape = RoundedCornerShape(scale.radiusLg),
    title = { Text(title, fontSize = scale.textLg, fontWeight = FontWeight.SemiBold) },
    text = content,
    confirmButton = ok,
    dismissButton = { Button(stringResource(R.string.onesdk_chat_cancel), onClick = close) },
)
