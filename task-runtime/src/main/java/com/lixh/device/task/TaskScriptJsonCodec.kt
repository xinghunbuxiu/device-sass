package com.lixh.device.task

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Strict JSON boundary for scripts received from the PWA/task service.
 *
 * Unknown fields and action names are rejected so a newer or malicious payload
 * cannot silently acquire behavior that this Agent does not understand.
 */
object TaskScriptJsonCodec {
    private const val MAX_JSON_LENGTH = 65_536

    fun decode(json: String): TaskScript {
        require(json.length <= MAX_JSON_LENGTH) { "Task script payload is too large." }

        val root = try {
            JsonParser.parseString(json)
        } catch (_: Exception) {
            throw IllegalArgumentException("Task script JSON is malformed.")
        }

        require(root.isJsonObject) { "Task script must be a JSON object." }
        val objectValue = root.asJsonObject
        requireOnlyKeys(objectValue, setOf("schemaVersion", "scriptId", "version", "steps"))

        val schemaVersion = objectValue.requiredInt("schemaVersion")
        val scriptId = objectValue.requiredString("scriptId")
        val version = objectValue.requiredInt("version")
        val stepArray = objectValue.requiredArray("steps")
        require(stepArray.size() <= TaskScript.MAX_STEP_COUNT) { "Task script has too many steps." }

        val steps = stepArray.mapIndexed { index, element ->
            require(element.isJsonObject) { "Task step at index $index must be an object." }
            decodeStep(element.asJsonObject)
        }

        return TaskScript(schemaVersion, scriptId, version, steps)
    }

    fun encode(script: TaskScript): String {
        val root = JsonObject().apply {
            addProperty("schemaVersion", script.schemaVersion)
            addProperty("scriptId", script.scriptId)
            addProperty("version", script.version)
            add("steps", JsonArray().apply {
                script.steps.forEach { step -> add(encodeStep(step)) }
            })
        }
        return root.toString()
    }

    private fun decodeStep(value: JsonObject): TaskStep {
        val id = value.requiredString("id")
        val actionName = value.requiredString("action")
        val timeoutMs = value.optionalLong("timeoutMs") ?: DEFAULT_STEP_TIMEOUT_MS
        val retryLimit = value.optionalInt("retryLimit") ?: 0

        val action = when (actionName) {
            "wait" -> {
                value.requireOnly(setOf("id", "action", "timeoutMs", "retryLimit", "durationMs"))
                WaitAction(value.requiredLong("durationMs"))
            }
            "capture_screen" -> {
                value.requireOnly(setOf("id", "action", "timeoutMs", "retryLimit"))
                CaptureScreenAction
            }
            "find_text" -> {
                value.requireOnly(setOf("id", "action", "timeoutMs", "retryLimit", "text", "minimumConfidence"))
                FindTextAction(
                    value.requiredString("text"),
                    value.optionalFloat("minimumConfidence") ?: DEFAULT_MINIMUM_CONFIDENCE
                )
            }
            "tap_text" -> {
                value.requireOnly(setOf("id", "action", "timeoutMs", "retryLimit", "text", "minimumConfidence"))
                TapTextAction(
                    value.requiredString("text"),
                    value.optionalFloat("minimumConfidence") ?: DEFAULT_MINIMUM_CONFIDENCE
                )
            }
            "assert_text" -> {
                value.requireOnly(setOf("id", "action", "timeoutMs", "retryLimit", "text", "minimumConfidence"))
                AssertTextAction(
                    value.requiredString("text"),
                    value.optionalFloat("minimumConfidence") ?: DEFAULT_MINIMUM_CONFIDENCE
                )
            }
            "finish" -> {
                value.requireOnly(setOf("id", "action", "timeoutMs", "retryLimit", "resultCode"))
                FinishAction(value.optionalString("resultCode") ?: "success")
            }
            else -> throw IllegalArgumentException("Unsupported task action.")
        }

        return TaskStep(id, action, timeoutMs, retryLimit)
    }

    private fun encodeStep(step: TaskStep): JsonObject = JsonObject().apply {
        addProperty("id", step.id)
        addProperty("timeoutMs", step.timeoutMs)
        addProperty("retryLimit", step.retryLimit)
        when (val action = step.action) {
            is WaitAction -> {
                addProperty("action", "wait")
                addProperty("durationMs", action.durationMs)
            }
            CaptureScreenAction -> addProperty("action", "capture_screen")
            is FindTextAction -> {
                addProperty("action", "find_text")
                addProperty("text", action.text)
                addProperty("minimumConfidence", action.minimumConfidence)
            }
            is TapTextAction -> {
                addProperty("action", "tap_text")
                addProperty("text", action.text)
                addProperty("minimumConfidence", action.minimumConfidence)
            }
            is AssertTextAction -> {
                addProperty("action", "assert_text")
                addProperty("text", action.text)
                addProperty("minimumConfidence", action.minimumConfidence)
            }
            is FinishAction -> {
                addProperty("action", "finish")
                addProperty("resultCode", action.resultCode)
            }
        }
    }

    private fun JsonObject.requiredString(name: String): String {
        val element = get(name)
        require(element != null && element.isJsonPrimitive && element.asJsonPrimitive.isString) {
            "Required string field '$name' is missing or invalid."
        }
        return element.asString
    }

    private fun JsonObject.optionalString(name: String): String? {
        if (!has(name)) return null
        val element = get(name)
        require(element != null && element.isJsonPrimitive && element.asJsonPrimitive.isString) {
            "Optional string field '$name' is invalid."
        }
        return element.asString
    }

    private fun JsonObject.requiredInt(name: String): Int =
        requiredLong(name).also { require(it in Int.MIN_VALUE..Int.MAX_VALUE) }.toInt()

    private fun JsonObject.optionalInt(name: String): Int? =
        optionalLong(name)?.also { require(it in Int.MIN_VALUE..Int.MAX_VALUE) }?.toInt()

    private fun JsonObject.requiredLong(name: String): Long {
        val element = get(name)
        require(element != null && element.isJsonPrimitive && element.asJsonPrimitive.isNumber) {
            "Required integer field '$name' is missing or invalid."
        }
        val number = element.asString.toLongOrNull()
        require(number != null) { "Field '$name' must be an integer." }
        return number
    }

    private fun JsonObject.optionalLong(name: String): Long? {
        if (!has(name)) return null
        val element = get(name)
        require(element != null && element.isJsonPrimitive && element.asJsonPrimitive.isNumber) {
            "Optional integer field '$name' is invalid."
        }
        val number = element.asString.toLongOrNull()
        require(number != null) { "Field '$name' must be an integer." }
        return number
    }

    private fun JsonObject.optionalFloat(name: String): Float? {
        if (!has(name)) return null
        val element = get(name)
        require(element != null && element.isJsonPrimitive && element.asJsonPrimitive.isNumber) {
            "Optional number field '$name' is invalid."
        }
        return element.asFloat
    }

    private fun JsonObject.requiredArray(name: String): JsonArray {
        val element = get(name)
        require(element != null && element.isJsonArray) { "Required array field '$name' is missing." }
        return element.asJsonArray
    }

    private fun requireOnlyKeys(value: JsonObject, allowed: Set<String>) {
        require(value.keySet().all { it in allowed }) { "Task script contains unsupported fields." }
    }

    private fun JsonObject.requireOnly(allowed: Set<String>) = requireOnlyKeys(this, allowed)

    private companion object {
        const val DEFAULT_STEP_TIMEOUT_MS = 15_000L
        const val DEFAULT_MINIMUM_CONFIDENCE = 0.8f
    }
}
