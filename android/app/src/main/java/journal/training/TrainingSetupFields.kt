package journal.training

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection

@Composable
internal fun TrainingSetupFields(card: TrainingRow, enabled: Boolean, onEdit: (TrainingRow) -> Unit) {
    TargetTypeInput(card.targetType, enabled) { onEdit(card.copy(targetType = it)) }
    CountInput(R.string.training_planned_series, card.plannedSeries, enabled) { onEdit(card.copy(plannedSeries = it)) }
    CountInput(R.string.training_shots_per_series, card.shotsPerSeries, enabled) { onEdit(card.copy(shotsPerSeries = it)) }
    EquipmentInput(R.string.training_weapon, EquipmentKind.Weapon, card.weaponName, enabled) {
        onEdit(card.copy(weaponName = it))
    }
    EquipmentInput(R.string.training_pellets, EquipmentKind.Pellets, card.pelletName, enabled) {
        onEdit(card.copy(pelletName = it))
    }
}

@Composable
private fun EquipmentInput(label: Int, kind: EquipmentKind, value: String?, enabled: Boolean, onEdit: (String) -> Unit) {
    val context = LocalContext.current
    val store = remember(context, kind) {
        EquipmentCards(context.getSharedPreferences("journal-profile", Context.MODE_PRIVATE), kind)
    }
    var options by remember(store) { mutableStateOf(emptyList<String>()) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val fieldLabel = stringResource(label)
    val chooseLabel = stringResource(R.string.training_choose_equipment, fieldLabel)

    TrainingDropdown(fieldLabel, value, enabled, chooseLabel,
        onOpen = { options = store.read().map { it.name }.distinct() },
    ) { rowHeight, dismiss ->
        for (name in options) {
            DropdownMenuItem(modifier = Modifier.height(rowHeight),
                text = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = {
                dismiss()
                onEdit(name)
            })
        }
        DropdownMenuItem(
            modifier = Modifier.height(rowHeight),
            text = { Text(stringResource(kind.addLabel), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_history_plus), null, Modifier.size(18.dp)) },
            onClick = {
                dismiss()
                adding = true
            },
        )
    }
    if (adding) {
        EquipmentEditor(kind, existing = null, onDismiss = { adding = false }, onSave = { card ->
            store.save(card, adding = true)
            onEdit(card.name)
            adding = false
        })
    }
}

private enum class TargetType(val key: String, val label: Int) {
    AirRifle("air_rifle_10m", R.string.target_air_rifle_10m),
    AirPistol("air_pistol_10m", R.string.target_air_pistol_10m),
}

@Composable
private fun TargetTypeInput(value: String?, enabled: Boolean, onEdit: (String) -> Unit) {
    val label = stringResource(R.string.training_target_type)
    val selected = TargetType.entries.find { it.key == value }
    val display = selected?.let { stringResource(it.label) } ?: value
    TrainingDropdown(label, display, enabled, label) { _, dismiss ->
        for (target in TargetType.entries) {
            DropdownMenuItem(text = { Text(stringResource(target.label)) }, onClick = {
                dismiss()
                onEdit(target.key)
            })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrainingDropdown(
    fieldLabel: String, value: String?, enabled: Boolean, chooseLabel: String,
    onOpen: () -> Unit = {}, items: @Composable (Dp, () -> Unit) -> Unit,
) {
    JournalDropdown(enabled, onOpen, anchor = { modifier, expanded ->
        OutlinedTextField(
            value = value.orEmpty(), onValueChange = {}, readOnly = true, enabled = enabled,
            modifier = modifier.semantics { contentDescription = chooseLabel },
            label = { Text(fieldLabel) }, singleLine = true, shape = MaterialTheme.shapes.medium,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
        )
    }, items = items)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JournalDropdown(
    enabled: Boolean,
    onOpen: () -> Unit = {},
    anchor: @Composable (Modifier, Boolean) -> Unit,
    items: @Composable (Dp, () -> Unit) -> Unit,
) {
    var expanded by remember(enabled) { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { open ->
        if (open) onOpen()
        expanded = open
    }) {
        anchor(Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled), expanded)
        val colors = MaterialTheme.colorScheme
        val menuShape = MaterialTheme.shapes.medium
        val scroll = rememberScrollState()
        LaunchedEffect(expanded) { if (expanded) scroll.scrollTo(0) }
        val rowHeight = with(LocalDensity.current) {
            maxOf(48.dp, MaterialTheme.typography.labelLarge.lineHeight.toDp() + 16.dp).roundToPx().toDp()
        }
        // Material menus reserve 8 dp above and below their scrollable content.
        val menuPadding = 8.dp
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            scrollState = scroll,
            shape = menuShape,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 3.dp,
            modifier = Modifier.heightIn(max = rowHeight * 3 + menuPadding * 2).journalGlass(menuShape).drawWithContent {
                drawContent()
                val range = scroll.maxValue
                val viewport = scroll.viewportSize.toFloat()
                if (range in 1 until Int.MAX_VALUE && viewport > 0f) {
                    val width = 3.dp.toPx()
                    val inset = 4.dp.toPx()
                    val x = if (layoutDirection == LayoutDirection.Ltr) size.width - inset - width else inset
                    val height = (viewport * (viewport / (viewport + range))).coerceIn(minOf(16.dp.toPx(), viewport), viewport)
                    val y = menuPadding.toPx() + (viewport - height) * (scroll.value.toFloat() / range)
                    drawRoundRect(colors.outline.copy(alpha = 0.5f), Offset(x, y), Size(width, height), CornerRadius(width / 2))
                }
            },
        ) {
            items(rowHeight) { expanded = false }
        }
    }
}

@Composable
private fun CountInput(label: Int, value: Int?, enabled: Boolean, onEdit: (Int?) -> Unit) {
    OutlinedTextField(value?.toString().orEmpty(), { text ->
        if (text.isEmpty()) onEdit(null)
        else text.toIntOrNull()?.takeIf { it > 0 }?.let(onEdit)
    }, Modifier.fillMaxWidth(), enabled = enabled, label = { Text(stringResource(label)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true,
        shape = MaterialTheme.shapes.medium)
}
