package com.example.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.example.domain.BillingCalculator
import com.example.i18n.LocalAppStrings
import com.example.ui.theme.MotionTokens
import com.example.ui.theme.rememberAnimatorDurationScale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarDatePickerField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean = true,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val animatorScale = rememberAnimatorDurationScale()
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    val isValid = BillingCalculator.isValidDate(value)
    val showError = value.isNotBlank() && !isValid

    Column(
        modifier = modifier.animateContentSize(
            MotionTokens.tweenOrSnap(MotionTokens.DURATION_FAST_MS, animatorScale)
        )
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            singleLine = true,
            enabled = enabled,
            isError = showError,
            supportingText = if (showError) {
                { Text(strings.invalidCalendarDateError) }
            } else {
                null
            },
            trailingIcon = {
                IconButton(
                    onClick = { if (enabled) showDatePicker = true },
                    enabled = enabled,
                    modifier = Modifier.testTag("${testTag}_picker_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.CalendarToday,
                        contentDescription = strings.pickDateButton
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        )
    }

    if (showDatePicker) {
        val initialMillis = BillingCalculator.parseDateToUtcMillis(value)
            ?: BillingCalculator.parseDateToUtcMillis(BillingCalculator.currentLocalDate())
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)

        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val selected = datePickerState.selectedDateMillis
                        if (selected != null) {
                            onValueChange(BillingCalculator.formatUtcMillisToDate(selected))
                        }
                        showDatePicker = false
                    },
                    modifier = Modifier.testTag("${testTag}_picker_confirm")
                ) {
                    Text(strings.confirmActionButton)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(strings.cancelButton)
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }
}
