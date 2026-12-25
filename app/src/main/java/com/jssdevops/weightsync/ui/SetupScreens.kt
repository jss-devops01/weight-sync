package com.jssdevops.weightsync.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jssdevops.weightsync.R
import com.jssdevops.weightsync.homey.ScaleDevice
import com.jssdevops.weightsync.sync.Weighing

@Composable
fun ConnectScreen(
    savedAddress: String,
    hasSavedKey: Boolean,
    busy: Boolean,
    @StringRes error: Int?,
    onTest: (address: String, key: String) -> Unit,
) {
    var address by rememberSaveable { mutableStateOf(savedAddress) }
    // Not saveable, so the key never ends up in the saved instance state.
    var key by remember { mutableStateOf("") }

    ScreenColumn {
        Header(stringResource(R.string.step, 1))
        TitleBlock(stringResource(R.string.connect_title), stringResource(R.string.connect_intro))
        Field(
            label = stringResource(R.string.address_label),
            help = stringResource(R.string.address_help),
            placeholder = stringResource(R.string.address_placeholder),
            value = address,
            onChange = { address = it },
            keyboard = KeyboardType.Decimal,
        )
        Field(
            label = stringResource(R.string.key_label),
            help = stringResource(if (hasSavedKey) R.string.key_help_saved else R.string.key_help),
            placeholder = stringResource(if (hasSavedKey) R.string.key_placeholder_saved else R.string.key_placeholder),
            value = key,
            onChange = { key = it },
            keyboard = KeyboardType.Password,
            transformation = PasswordVisualTransformation(),
        )
        PushDown()
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (error != null) ErrorText(error)
            Text(stringResource(R.string.key_storage), style = Type.Small, color = Colors.Body)
            PrimaryButton(
                text = stringResource(if (busy) R.string.testing else R.string.test_connection),
                onClick = { onTest(address, key) },
                enabled = !busy,
            )
        }
    }
}

@Composable
fun ErrorText(@StringRes error: Int) {
    Text(
        stringResource(error),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = Type.Body.copy(fontWeight = FontWeight.Medium),
        color = Colors.Red,
    )
}

@Composable
private fun Field(
    label: String,
    help: String,
    placeholder: String,
    value: String,
    onChange: (String) -> Unit,
    keyboard: KeyboardType,
    transformation: VisualTransformation = VisualTransformation.None,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = Type.Label)
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            textStyle = Type.Body.copy(fontWeight = FontWeight.Medium),
            placeholder = { Text(placeholder, style = Type.Body, color = Colors.Muted) },
            singleLine = true,
            visualTransformation = transformation,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.White,
                unfocusedContainerColor = Color.White,
                focusedBorderColor = Colors.Blue,
                unfocusedBorderColor = Colors.Outline,
            ),
        )
        Text(help, style = Type.Small)
    }
}

@Composable
fun ChooseScreen(
    scales: List<ScaleDevice>,
    initialDeviceId: String?,
    initialCapabilityId: String?,
    describeRange: (capabilityId: String) -> String?,
    onContinue: (deviceId: String, capabilityId: String) -> Unit,
    onBack: () -> Unit,
) {
    var deviceId by rememberSaveable { mutableStateOf(initialDeviceId) }
    var capabilityId by rememberSaveable { mutableStateOf(initialCapabilityId) }
    val scale = scales.find { it.id == deviceId } ?: scales.first()
    val person = scale.people.find { it.capabilityId == capabilityId } ?: scale.people.first()

    ScreenColumn {
        Header(stringResource(R.string.step, 2))
        TitleBlock(stringResource(R.string.choose_title), stringResource(R.string.choose_intro))
        Options(stringResource(R.string.scale_label)) {
            scales.forEach { Option(it.name, it.room, it == scale) { deviceId = it.id } }
        }
        Options(stringResource(R.string.person_label)) {
            scale.people.forEach {
                Option(it.name, describeRange(it.capabilityId), it == person) { capabilityId = it.capabilityId }
            }
        }
        PushDown()
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PrimaryButton(stringResource(R.string.continue_button), { onContinue(scale.id, person.capabilityId) })
            SecondaryButton(stringResource(R.string.back), onBack)
        }
    }
}

@Composable
private fun Options(label: String, options: @Composable () -> Unit) {
    Column(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
        Text(label, style = Type.Label)
        options()
    }
}

@Composable
private fun Option(title: String, detail: String?, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .selectable(selected, role = Role.RadioButton, onClick = onSelect)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(14.dp),
        Alignment.CenterVertically,
    ) {
        RadioButton(
            selected,
            onClick = null,
            Modifier.size(22.dp),
            colors = RadioButtonDefaults.colors(selectedColor = Colors.Blue, unselectedColor = Colors.Outline),
        )
        Column {
            Text(title, style = Type.Label)
            if (detail != null) Text(detail, style = Type.Small)
        }
    }
}

/** [weighing] is null when Homey has no weight for this person yet. */
@Composable
fun FirstReadingScreen(weighing: Weighing?, format: Format, busy: Boolean, onSkip: () -> Unit, onSend: () -> Unit) {
    ScreenColumn {
        Header(stringResource(R.string.step, 3))
        if (weighing == null) {
            TitleBlock(stringResource(R.string.first_empty_title), stringResource(R.string.first_empty_intro))
        } else {
            TitleBlock(stringResource(R.string.first_title), stringResource(R.string.first_intro))
            Column(
                Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).padding(20.dp),
                Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        format.kg(weighing.kg),
                        Modifier.alignByBaseline(),
                        style = Type.Hero.copy(fontSize = 72.sp, lineHeight = 72.sp, letterSpacing = (-3).sp),
                    )
                    Text(stringResource(R.string.kg), Modifier.alignByBaseline(), style = Type.Unit, fontSize = 22.sp)
                }
                Text(
                    stringResource(R.string.first_time, format.dayAndTime(weighing.time, separator = ", ")),
                    style = Type.Body,
                )
            }
        }
        Text(stringResource(R.string.first_permission), style = Type.Body, color = Colors.Body)
        PushDown()
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val skip = if (weighing == null) R.string.continue_button else R.string.first_skip
            PrimaryButton(stringResource(skip), onSkip, enabled = !busy)
            if (weighing != null) SecondaryButton(stringResource(R.string.first_send), onSend, enabled = !busy)
        }
    }
}
