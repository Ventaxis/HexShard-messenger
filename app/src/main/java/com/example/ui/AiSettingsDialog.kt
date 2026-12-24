package com.example.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.data.SecurePrefsManager
import com.example.ui.theme.HexDanger
import com.example.ui.theme.HexDarkSurfaceElevated
import com.example.ui.theme.HexShardTeal
import com.example.ui.theme.HexShardTealLight
import com.example.ui.theme.HexTextPrimary
import com.example.ui.theme.HexTextSecondary
import java.util.Locale
import kotlin.math.roundToInt

private const val MAX_EXTRA_PROMPT = 700

/**
 * Small, careful tuning sheet for the AI personas.
 *
 * Everything here is a *hint* sent with the request: the edge function clamps the
 * values and keeps the persona identity on top, so the user can adjust style and
 * depth but cannot turn the assistant into a different (or unfiltered) model.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSettingsDialog(
    isRussian: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val accountId = remember { SecurePrefsManager.getUserId(context) }
    fun t(ru: String, en: String) = if (isRussian) ru else en

    val savedTemperature = remember { SecurePrefsManager.getAiTemperature(context, accountId) }
    var autoTemperature by remember { mutableStateOf(savedTemperature < 0f) }
    var temperature by remember {
        mutableStateOf(if (savedTemperature < 0f) 0.7f else savedTemperature)
    }
    var reasoning by remember { mutableStateOf(SecurePrefsManager.getAiReasoningEffort(context, accountId)) }
    var extraPrompt by remember { mutableStateOf(SecurePrefsManager.getAiExtraPrompt(context, accountId)) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = HexDarkSurfaceElevated,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                Text(
                    text = t("Настройки ИИ", "AI settings"),
                    color = HexTextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = t(
                        "Действует на обоих ассистентов. Сервер проверяет значения и не даёт выйти за безопасные пределы.",
                        "Applies to both assistants. The server validates values and keeps them inside safe limits."
                    ),
                    color = HexTextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )

                Spacer(modifier = Modifier.height(18.dp))

                // Temperature
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = t("Температура", "Temperature"),
                            color = HexTextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = t(
                                "Ниже — точнее и суше, выше — живее и свободнее.",
                                "Lower — more precise and dry, higher — livelier and freer."
                            ),
                            color = HexTextSecondary,
                            fontSize = 11.sp,
                            lineHeight = 14.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (autoTemperature) t("Авто", "Auto")
                        else String.format(Locale.US, "%.1f", temperature),
                        color = HexShardTealLight,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Slider(
                        value = temperature,
                        onValueChange = { temperature = (it * 10f).roundToInt() / 10f },
                        valueRange = 0f..1.2f,
                        steps = 11, // 0.0, 0.1 … 1.2 — 13 positions, 11 in between
                        enabled = !autoTemperature,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = t("Авто", "Auto"),
                        color = if (autoTemperature) HexTextPrimary else HexTextSecondary,
                        fontSize = 12.sp
                    )
                    Switch(
                        checked = autoTemperature,
                        onCheckedChange = { autoTemperature = it }
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Reasoning effort
                Text(
                    text = t("Уровень размышлений", "Reasoning level"),
                    color = HexTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = t(
                        "Насколько долго модель думает перед ответом. Выше — умнее на сложных вопросах, но медленнее.",
                        "How long the model thinks before answering. Higher — smarter on hard questions, but slower."
                    ),
                    color = HexTextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 14.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "auto" to t("Авто", "Auto"),
                        "low" to t("Низкий", "Low"),
                        "medium" to t("Средний", "Medium"),
                        "high" to t("Высокий", "High")
                    ).forEach { (value, label) ->
                        val selected = reasoning == value
                        FilterChip(
                            selected = selected,
                            onClick = { reasoning = value },
                            label = { Text(label, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = HexShardTeal.copy(alpha = 0.22f),
                                selectedLabelColor = HexShardTealLight,
                                labelColor = HexTextSecondary
                            )
                        )
                    }
                }
                if (reasoning == "medium") {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = t(
                            "Средний уровень применяется только к моделям, которые его поддерживают; остальные возьмут ближайший доступный.",
                            "Medium applies only to models that support it; others use the nearest available level."
                        ),
                        color = HexTextSecondary,
                        fontSize = 10.sp,
                        lineHeight = 13.sp
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Extra system instructions
                Text(
                    text = t("Дополнительные инструкции", "Extra instructions"),
                    color = HexTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = t(
                        "Добавляется к характеру ассистента. Личность и правила безопасности заменить нельзя.",
                        "Appended to the assistant's character. Identity and safety rules cannot be replaced."
                    ),
                    color = HexTextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 14.sp
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = extraPrompt,
                    onValueChange = { if (it.length <= MAX_EXTRA_PROMPT) extraPrompt = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 6,
                    placeholder = {
                        Text(
                            t("Например: отвечай короче и без лишних списков.", "e.g. answer shorter, skip long lists."),
                            fontSize = 12.sp,
                            color = HexTextSecondary
                        )
                    },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontFamily = com.example.ui.theme.OnestFamily),
                    supportingText = {
                        Text(
                            "${extraPrompt.length}/$MAX_EXTRA_PROMPT",
                            fontSize = 10.sp,
                            color = HexTextSecondary
                        )
                    }
                )

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = {
                            // Reset only touches the form; nothing is persisted until
                            // Save, so the button cannot silently rewrite settings.
                            autoTemperature = true
                            temperature = 0.7f
                            reasoning = "auto"
                            extraPrompt = ""
                        }
                    ) {
                        Text(t("Сбросить", "Reset"), color = HexDanger, fontSize = 13.sp)
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) {
                        Text(t("Отмена", "Cancel"), color = HexTextSecondary, fontSize = 13.sp)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            SecurePrefsManager.setAiTemperature(
                                context,
                                accountId,
                                if (autoTemperature) -1f else temperature
                            )
                            SecurePrefsManager.setAiReasoningEffort(context, accountId, reasoning)
                            SecurePrefsManager.setAiExtraPrompt(context, accountId, extraPrompt.trim())
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HexShardTeal,
                            contentColor = HexTextPrimary
                        )
                    ) {
                        Text(t("Сохранить", "Save"), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = t(
                        "Пузыри и отступы в чате не настраиваются — это оформление, оно одно для всех.",
                        "Bubbles and spacing are not configurable — that is app styling, shared by everyone."
                    ),
                    color = HexTextSecondary,
                    fontSize = 10.sp,
                    lineHeight = 13.sp
                )
            }
        }
    }
}