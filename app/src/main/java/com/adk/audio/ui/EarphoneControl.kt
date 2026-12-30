package com.adk.audio.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.adk.audio.R
import com.adk.audio.data.*
import com.adk.audio.platform.earphoneKey

@Composable
internal fun EarphoneCurve.modeLabel() = str(when (anc) {
    Anc.ON -> R.string.anc_on
    Anc.OFF -> R.string.anc_off
    Anc.AMBIENT -> R.string.anc_ambient
    Anc.UNSPECIFIED -> R.string.anc_unspecified
})

@Composable
internal fun HarmanPicker(s: Screen, tuning: EarphoneTuning?, dismiss: () -> Unit, complete: () -> Unit) {
    val output = s.routes.earphoneKey
    val active = tuning?.curve
    val registered = s.profile.earphoneId?.let(EarphoneCatalog::find)
    val hint = when {
        output == null -> str(R.string.earphone_missing)
        output.startsWith("temp:") -> str(R.string.temp_earphone)
        else -> str(R.string.choose_anc)
    }
    val device = s.routes.single?.name.orEmpty()
    EarphonePicker(active ?: registered, device, hint, output != null, false, dismiss) { id ->
        if (output != null) {
            s.vm.tune(output, if (id == tuning?.curveId) tuning else EarphoneTuning(id))
        }
        complete()
    }
}

@Composable
internal fun EarphonePicker(active: EarphoneCurve?, device: String, hint: String, canUse: Boolean,
    register: Boolean, dismiss: () -> Unit, copying: Boolean = false, acceptModel: (String) -> Unit) {
    val suggested = remember(device) { EarphoneCatalog.suggest(device) }
    var search by remember { mutableStateOf("") }
    var choice by remember { mutableStateOf(active) }
    val rows = remember(search, suggested, active) {
        fun key(value: String) = value.lowercase().filter { it.isLetterOrDigit() || it == '+' }
        val q = key(search)
        EarphoneCatalog.curves.filter { key(it.name).contains(q) || key(it.model).contains(q) }
            .sortedByDescending { it.model == (active?.model ?: suggested) }
    }
    val list = rememberLazyListState()
    LaunchedEffect(search) { list.scrollToItem(0) }
    val custom = register && search.isNotBlank() && rows.isEmpty()
    AdkDialog(if (register) str(R.string.register_earphone) else if (copying) str(R.string.eq_adapt) else str(R.string.harman_auto),
        dismiss, str(if (register) R.string.save else if (copying) R.string.eq_next else R.string.use),
        valid = canUse && (custom || choice != null && choice in rows), accept = {
            if (custom) acceptModel("custom:" + search.trim()) else choice?.let { acceptModel(it.id) }
        }) {
        Caption(listOf(device, hint).filter { it.isNotBlank() }.joinToString(" · "))
        OutlinedTextField(search, { search = it.filterNot(Char::isISOControl).take(48) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(str(R.string.earphone_search)) })
        if (rows.isEmpty()) Caption(str(if (custom) R.string.model_only else R.string.no_measurement))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp).selectableGroup(), state = list) {
            items(rows, key = { it.id }) { curve ->
                val selected = choice == curve
                Row(Modifier.fillMaxWidth().heightIn(min = 58.dp)
                    .selectable(selected, interactionSource = null, indication = null, role = Role.RadioButton) { choice = curve }
                    .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(curve.name, style = MaterialTheme.typography.titleSmall)
                        Caption(curve.modeLabel(), highlight = selected)
                    }
                    RadioButton(selected, onClick = null)
                }
            }
        }
        choice?.takeIf { it in rows }?.let {
            Caption(it.credit, highlight = true)
            Caption(it.name + " · " + it.modeLabel() + " · " + it.target)
            if (!copying) MiniCurve(-15f, 15f) { it.correction.byFrequency.values.toList() }
        }
        OpraCredit()
    }
}

@Composable
internal fun OpraCredit() {
    val link = LocalUriHandler.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Image(painterResource(R.drawable.opra_logo), "OPRA",
            Modifier.background(Color.White).padding(4.dp).width(62.dp).height(25.dp))
        TextButton(shape = MaterialTheme.shapes.medium,
            onClick = { runCatching { link.openUri("https://github.com/opra-project/OPRA") } }) {
            Text("OPRA · CC BY-SA 4.0")
        }
    }
}
