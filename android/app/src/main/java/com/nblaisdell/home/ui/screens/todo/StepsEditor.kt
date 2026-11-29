package com.nblaisdell.home.ui.screens.todo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.nblaisdell.home.data.todo.TodoStep
import com.nblaisdell.home.ui.theme.HomeTheme
import java.util.UUID

/**
 * Checklist steps (HOME-73), e.g. a Morning Routine's "Brush teeth", "Make bed", "Vitamins".
 * The to-do counts as done only once every step is checked, and the steps start unchecked on
 * each new occurrence. Step ids stay fixed through renames so checked steps stay checked.
 */
@Composable
internal fun StepsEditor(steps: List<TodoStep>, onChange: (List<TodoStep>) -> Unit) {
    var newStep by remember { mutableStateOf("") }
    fun addStep() {
        val title = newStep.trim()
        if (title.isNotEmpty() && steps.size < MAX_STEPS) {
            onChange(steps + TodoStep(UUID.randomUUID().toString(), title))
            newStep = ""
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.extraSmall)) {
        steps.forEachIndexed { index, step ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = step.title,
                    onValueChange = { title -> onChange(steps.map { if (it.id == step.id) it.copy(title = title) else it }) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { onChange(steps.toMutableList().apply { add(index - 1, removeAt(index)) }) },
                    enabled = index > 0,
                ) { Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Move ${step.title} up") }
                IconButton(onClick = { onChange(steps - step) }) {
                    Icon(Icons.Filled.Close, contentDescription = "Remove ${step.title}")
                }
            }
        }
        if (steps.size < MAX_STEPS) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newStep,
                    onValueChange = { newStep = it },
                    placeholder = { Text(if (steps.isEmpty()) "Add a step (optional)" else "Add another step") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addStep() }),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = ::addStep, enabled = newStep.isNotBlank()) {
                    Icon(Icons.Filled.Add, contentDescription = "Add step")
                }
            }
        }
    }
}

/** The API's limit. */
private const val MAX_STEPS = 50
