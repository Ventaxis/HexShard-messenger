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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.data.SecurePrefsManager
import com.example.network.AiAssistantService
import com.example.network.AiCapabilities
import com.example.network.AiModelOption
import com.example.ui.theme.HexDanger
import com.example.ui.theme.HexDarkSurfaceElevated
import com.example.ui.theme.HexOnAccent
import com.example.ui.theme.HexShardTeal
import com.example.ui.theme.HexShardTealLight
import com.example.ui.theme.HexTextPrimary
import com.example.ui.theme.HexTextSecondary
import java.util.Locale
import kotlin.math.roundToInt

private const val MAX_EXTRA_PROMPT = 700

/** Editable settings of one persona (HexShard AI / Ventaxis AI are independent). */
private data class PersonaDraft(
    val autoTemperature: Boolean,
    val temperature: Float,
    val reasoning: String,
    val extraPrompt: String
)

/**
 * Per-persona tuning sheet for the AI assistants.
 *
 * HexShard AI (persona "hexagon") and Ventaxis AI (persona "ventaxis") keep
 * completely separate settings: temperature, reasoning level and extra
 * instructions are stored per persona in secure prefs. The reasoning chips are
 * built from the model capability map (ai-models endpoint, refreshed by the
 * server every 5 hours): a level that the persona's model does not accept is
 * never offered, and a previously saved unsupported level falls back to "auto".
 *
 * Everything is a hint sent with the request: the edge function clamps the
 * values, checks the level against the same capability map and keeps the
 * persona identity on top, so the user can adjust style and depth but cannot
 * turn the assistant into a different (or unfiltered) model.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSettingsDialog(
    isRussian: Boolean,
    onDismiss: () -> Unit,
    initialPersona: AiModelOption = AiModelOption.HEXAGON
) {
    val context = LocalContext.current
    val accountId = remember { SecurePrefsManager.getUserId(context) }
    val aiService = remember { AiAssistantService(context.applicationContext) }
    fun t(ru: String, en: String) = if (isRussian) ru else en

    var capabilities by remember { mutableStateOf(AiAssistantService.capabilitiesOrDefaults(context)) }
    var activePersona by remember { mutableStateOf(initialPersona) }
    val drafts = remember { mutableStateMapOf<String, PersonaDraft>() }

    fun levelsOf(persona: AiModelOption): List<String> =
        capabilities.levelsFor(persona.personaId)

    fun readDraft(persona: AiModelOption): PersonaDraft {
        val personaId = persona.personaId.lowercase()
        val savedTemperature = SecurePrefsManager.getAiTemperature(context, accountId, personaId)
        val levels = capabilities.levelsFor(personaId)
        val savedReasoning = SecurePrefsManager.getAiReasoningEffort(context, accountId, personaId)
        val validReasoning = if (savedReasoning == "auto" || levels.contains(savedReasoning)) savedReasoning else "auto"
        return PersonaDraft(
            autoTemperature = savedTemperature < 0f,
            temperature = if (savedTemperature < 0f) 0.7f else savedTemperature,
            reasoning = validReasoning,
            extraPrompt = SecurePrefsManager.getAiExtraPrompt(context, accountId, personaId)
        )
    }

    val activeKey = activePersona.personaId.lowercase()
    val draft = drafts[activeKey] ?: readDraft(activePersona)
    fun updateDraft(transform: (PersonaDraft) -> PersonaDraft) {
        drafts[activeKey] = transform(draft)
    }

    // Load the capability map once (5-hour client cache; falls back to the
    // cached map / static defaults when the network is unavailable) and drop a
    // saved level that the freshly loaded model no longer supports.
    LaunchedEffect(Unit) {
        capabilities = aiService.fetchCapabilities()
    }
    LaunchedEffect(activeKey, capabilities) {
        val current = drafts[activeKey] ?: readDraft(activePersona)
        val levels = levelsOf(activePersona)
        if (current.reasoning != "auto" && !levels.contains(current.reasoning)) {
            drafts[activeKey] = current.copy(reasoning = "auto")
        } else if (drafts[activeKey] == null) {
            drafts[activeKey] = current
        }
    }

    val levelLabels: List<Pair<String, String>> = buildList {
        add("auto" to t("Авто", "Auto"))
        for (level in levelsOf(activePersona)) {
            add(
                level to when (level) {
                    "low" -> t("Низкий", "Low")
                    "medium" -> t("Средний", "Medium")
                    "high" -> t("Высокий", "High")
                    else -> level
                }
            )
        }
    }
    val activeLevels = levelsOf(activePersona)
    val primaryModel = capabilities.personas[activeKey]?.primaryModel.orEmpty()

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
                        "У каждого ассистента свои настройки и свой набор уровней размышления. Сервер проверяет значения и не даёт выйти за безопасные пределы.",
                        "Each assistant has its own settings and its own reasoning levels. The server validates values and keeps them inside safe limits."
                    ),
                    color = HexTextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Persona switcher: HexShard AI and Ventaxis AI are configured separately.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (option in AiModelOption.entries) {
                        val selected = option == activePersona
                        FilterChip(
                            selected = selected,
                            onClick = { activePersona = option },
                            label = { Text(option.displayName, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = HexShardTeal.copy(alpha = 0.22f),
                                selectedLabelColor = HexShardTealLight,
                                labelColor = HexTextSecondary
                            )
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (primaryModel.isNotBlank()) {
                        t("Модель: ", "Model: ") + primaryModel
                    } else {
                        activePersona.displayName
                    },
                    color = HexTextSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.testTag("ai_settings_active_model")
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Temperature (per persona)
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
                        text = if (draft.autoTemperature) t("Авто", "Auto")
                        else String.format(Locale.US, "%.1f", draft.temperature),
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
                        value = draft.temperature,
                        onValueChange = { value ->
                            val rounded = (value * 10f).roundToInt() / 10f
                            updateDraft { it.copy(temperature = rounded) }
                        },
                        valueRange = 0f..1.2f,
                        steps = 11, // 0.0, 0.1 … 1.2 — 13 positions, 11 in between
                        enabled = !draft.autoTemperature,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = t("Авто", "Auto"),
                        color = if (draft.autoTemperature) HexTextPrimary else HexTextSecondary,
                        fontSize = 12.sp
                    )
                    HexSwitch(
                        checked = draft.autoTemperature,
                        onCheckedChange = { checked -> updateDraft { it.copy(autoTemperature = checked) } }
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Reasoning effort: only levels supported by the persona's model.
                Text(
                    text = t("Уровень размышлений", "Reasoning level"),
                    color = HexTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = t(
                        "Насколько долго модель думает перед ответом. Выше — умнее на сложных вопросах, но медленнее. Набор уровней зависит от модели этого ассистента.",
                        "How long the model thinks before answering. Higher — smarter on hard questions, but slower. The available levels depend on this assistant's model."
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
                    levelLabels.forEach { (value, label) ->
                        val selected = draft.reasoning == value
                        FilterChip(
                            selected = selected,
                            onClick = { updateDraft { it.copy(reasoning = value) } },
                            label = { Text(label, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = HexShardTeal.copy(alpha = 0.22f),
                                selectedLabelColor = HexShardTealLight,
                                labelColor = HexTextSecondary
                            ),
                            modifier = Modifier.testTag("ai_reasoning_chip_$value")
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (activeLevels.isEmpty()) {
                        t(
                            "Эта модель не поддерживает выбор уровня размышления — используется «Авто».",
                            "This model has no selectable reasoning level — Auto is used."
                        )
                    } else {
                        t(
                            "Для ${activePersona.displayName} доступны: Авто, " +
                                activeLevels.joinToString(", ") { lvl ->
                                    when (lvl) {
                                        "low" -> "Низкий"
                                        "medium" -> "Средний"
                                        "high" -> "Высокий"
                                        else -> lvl
                                    }
                                },
                            "Available for ${activePersona.displayName}: Auto, " +
                                activeLevels.joinToString(", ") { lvl ->
                                    when (lvl) {
                                        "low" -> "Low"
                                        "medium" -> "Medium"
                                        "high" -> "High"
                                        else -> lvl
                                    }
                                }
                        )
                    },
                    color = HexTextSecondary,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    modifier = Modifier.testTag("ai_reasoning_levels_hint")
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Extra system instructions (per persona)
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
                    value = draft.extraPrompt,
                    onValueChange = { value ->
                        if (value.length <= MAX_EXTRA_PROMPT) updateDraft { it.copy(extraPrompt = value) }
                    },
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
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontFamily = com.example.ui.theme.HexFontFamily),
                    supportingText = {
                        Text(
                            "${draft.extraPrompt.length}/$MAX_EXTRA_PROMPT",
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
                            // Reset only touches the active persona's form; nothing is
                            // persisted until Save, so it cannot silently rewrite settings.
                            drafts[activeKey] = PersonaDraft(
                                autoTemperature = true,
                                temperature = 0.7f,
                                reasoning = "auto",
                                extraPrompt = ""
                            )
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
                            // Persist every persona: the active draft plus untouched
                            // saved values for the other one, each validated against
                            // its own capability levels.
                            for (option in AiModelOption.entries) {
                                val key = option.personaId.lowercase()
                                val d = drafts[key] ?: readDraft(option)
                                val levels = capabilities.levelsFor(key)
                                val safeReasoning = if (d.reasoning == "auto" || levels.contains(d.reasoning)) {
                                    d.reasoning
                                } else {
                                    "auto"
                                }
                                SecurePrefsManager.setAiTemperature(
                                    context,
                                    accountId,
                                    key,
                                    if (d.autoTemperature) -1f else d.temperature
                                )
                                SecurePrefsManager.setAiReasoningEffort(context, accountId, key, safeReasoning)
                                SecurePrefsManager.setAiExtraPrompt(context, accountId, key, d.extraPrompt.trim())
                            }
                            onDismiss()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HexShardTeal,
                            contentColor = HexOnAccent
                        )
                    ) {
                        Text(t("Сохранить", "Save"), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = t(
                        "Настройки HexShard AI и Ventaxis AI хранятся отдельно. Список уровней сервер обновляет автоматически (опрос моделей раз в 5 часов).",
                        "HexShard AI and Ventaxis AI settings are stored separately. The level list is refreshed by the server automatically (model probe every 5 hours)."
                    ),
                    color = HexTextSecondary,
                    fontSize = 10.sp,
                    lineHeight = 13.sp
                )
            }
        }
    }
}
