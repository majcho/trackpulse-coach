package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.HrZone
import com.example.ui.theme.LocalTrackPulseColors
import com.example.ui.theme.color

@Composable
fun TpCard(
    modifier: Modifier = Modifier,
    containerColor: Color = LocalTrackPulseColors.current.bgCard,
    borderColor: Color = LocalTrackPulseColors.current.border,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            content = content
        )
    }
}

enum class TagTone { NEW, SHEETS, WARN, NEUTRAL }

@Composable
fun StatusTag(
    text: String,
    tone: TagTone = TagTone.NEUTRAL,
    modifier: Modifier = Modifier
) {
    val c = LocalTrackPulseColors.current
    val (bg, fg, border) = when (tone) {
        TagTone.NEW -> Triple(c.tagNewBg, c.tagNewText, c.tagNewBorder)
        TagTone.SHEETS -> Triple(c.tagSheetsBg, c.tagSheetsText, c.tagSheetsBorder)
        TagTone.WARN -> Triple(c.tagWarnBg, c.tagWarnText, c.tagWarnBorder)
        TagTone.NEUTRAL -> Triple(c.bgElevated, c.textMuted, c.border)
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun ZoneBadge(zone: HrZone, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(zone.color())
            .padding(horizontal = 12.dp, vertical = 5.dp)
    ) {
        Text(
            text = zone.label,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

enum class TpButtonStyle { DEFAULT, PRIMARY, SUCCESS, DANGER, WARNING, ACCENT }

@Composable
fun TpButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: TpButtonStyle = TpButtonStyle.DEFAULT,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    compact: Boolean = false,
    tag: String? = null
) {
    val c = LocalTrackPulseColors.current
    val (bg, fg, border) = when (style) {
        TpButtonStyle.DEFAULT -> Triple(c.bgElevated, c.text, c.border)
        TpButtonStyle.PRIMARY -> Triple(c.primary, Color.White, c.primary)
        TpButtonStyle.SUCCESS -> Triple(c.success, Color.White, c.success)
        TpButtonStyle.DANGER -> Triple(c.danger, Color.White, c.danger)
        TpButtonStyle.WARNING -> Triple(c.warning, Color.White, c.warning)
        TpButtonStyle.ACCENT -> Triple(c.accent, Color.White, c.accent)
    }
    val mod = if (tag != null) modifier.testTag(tag) else modifier
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = mod.heightIn(min = if (compact) 40.dp else 48.dp),
        shape = RoundedCornerShape(if (compact) 8.dp else 10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = bg,
            contentColor = fg,
            disabledContainerColor = bg.copy(alpha = 0.45f),
            disabledContentColor = fg.copy(alpha = 0.6f)
        ),
        border = BorderStroke(1.dp, border),
        contentPadding = PaddingValues(
            horizontal = if (compact) 10.dp else 14.dp,
            vertical = if (compact) 6.dp else 10.dp
        )
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(if (compact) 16.dp else 18.dp)
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun TpPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalTrackPulseColors.current
    Surface(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(9.dp),
        color = if (selected) c.primary else c.bgElevated,
        border = BorderStroke(1.dp, if (selected) c.primary else c.border)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                color = if (selected) Color.White else c.text,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@Composable
fun TpCheckboxRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String,
    modifier: Modifier = Modifier
) {
    val c = LocalTrackPulseColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = CheckboxDefaults.colors(checkedColor = c.primary, uncheckedColor = c.border)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = c.text
        )
    }
}

@Composable
fun TpDropdownSelector(
    label: String,
    selectedValue: String,
    options: List<Pair<String, String>>, // value to display label
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalTrackPulseColors.current
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.first == selectedValue }?.second ?: selectedValue

    Column(modifier = modifier) {
        if (label.isNotEmpty()) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = c.textMuted,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        Box {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { expanded = true },
                shape = RoundedCornerShape(10.dp),
                color = c.bgInput,
                border = BorderStroke(1.dp, c.border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = selectedLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Default.ArrowDropDown,
                        contentDescription = label.ifEmpty { "Auswählen" },
                        tint = c.textMuted
                    )
                }
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.background(c.bgCard)
            ) {
                options.forEach { (value, display) ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = display,
                                color = if (value == selectedValue) c.accent else c.text,
                                fontWeight = if (value == selectedValue) FontWeight.Bold else FontWeight.Normal
                            )
                        },
                        onClick = {
                            expanded = false
                            onSelect(value)
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun TpTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 6,
    mono: Boolean = false
) {
    val c = LocalTrackPulseColors.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text(placeholder, color = c.textMuted, fontSize = if (mono) 12.sp else 13.sp) },
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        textStyle = if (mono) {
            MaterialTheme.typography.bodySmall.copy(
                fontFamily = com.example.ui.theme.JetBrainsMonoFont,
                color = c.text
            )
        } else {
            MaterialTheme.typography.bodyMedium.copy(color = c.text)
        },
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = c.bgInput,
            unfocusedContainerColor = c.bgInput,
            focusedBorderColor = c.primary,
            unfocusedBorderColor = c.border,
            cursorColor = c.accent
        )
    )
}

@Composable
fun HrSparkline(
    samples: List<Int>,
    modifier: Modifier = Modifier
) {
    if (samples.size < 2) return
    val c = LocalTrackPulseColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(c.bgInput)
            .border(1.dp, c.border, RoundedCornerShape(8.dp))
            .padding(6.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(40.dp)) {
            val minV = samples.min().toFloat()
            val maxV = samples.max().toFloat()
            val span = (maxV - minV).coerceAtLeast(1f)
            val step = (samples.size / 120).coerceAtLeast(1)
            val path = Path()
            var first = true
            var i = 0
            while (i < samples.size) {
                val x = (i.toFloat() / (samples.size - 1).coerceAtLeast(1)) * (size.width - 4f) + 2f
                val y = size.height - 4f - ((samples[i] - minV) / span) * (size.height - 8f)
                if (first) {
                    path.moveTo(x, y)
                    first = false
                } else {
                    path.lineTo(x, y)
                }
                i += step
            }
            if ((samples.size - 1) % step != 0) {
                val last = samples.last()
                val x = size.width - 2f
                val y = size.height - 4f - ((last - minV) / span) * (size.height - 8f)
                path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = Color(0xFF38BDF8),
                style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            // Subtle baseline reference
            drawLine(
                color = c.border.copy(alpha = 0.35f),
                start = Offset(0f, size.height / 2f),
                end = Offset(size.width, size.height / 2f),
                strokeWidth = 1f
            )
        }
    }
}
