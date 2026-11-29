package com.nblaisdell.home.data.local

import androidx.room.TypeConverter
import com.nblaisdell.home.data.todo.TodoStep
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Room column converters for the to-do tables. Dates are ISO `YYYY-MM-DD` text, so they sort
 * and compare correctly in SQL; times are local `HH:mm`, the same format the API uses. Lists
 * are JSON text.
 */
class Converters {
    @TypeConverter
    fun dateToText(date: LocalDate?): String? = date?.toString()

    @TypeConverter
    fun textToDate(text: String?): LocalDate? = text?.let(LocalDate::parse)

    @TypeConverter
    fun timeToText(time: LocalTime?): String? = time?.format(HH_MM)

    @TypeConverter
    fun textToTime(text: String?): LocalTime? = text?.let(LocalTime::parse)

    @TypeConverter
    fun stepsToText(steps: List<TodoStep>): String = json.encodeToString(STEPS, steps)

    @TypeConverter
    fun textToSteps(text: String): List<TodoStep> = json.decodeFromString(STEPS, text)

    @TypeConverter
    fun idsToText(ids: List<String>): String = json.encodeToString(IDS, ids)

    @TypeConverter
    fun textToIds(text: String): List<String> = json.decodeFromString(IDS, text)

    companion object {
        val HH_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        private val json: Json = Json { ignoreUnknownKeys = true }
        private val STEPS: KSerializer<List<TodoStep>> = ListSerializer(TodoStep.serializer())
        private val IDS: KSerializer<List<String>> = ListSerializer(String.serializer())
    }
}
