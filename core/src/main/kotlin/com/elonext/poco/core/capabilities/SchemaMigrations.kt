package com.elonext.poco.core.capabilities

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

public class UnsupportedSchemaException(message: String) : IllegalArgumentException(message)

/** Cadeia de migrações v → v+1 aplicada antes da leitura tipada. Versões futuras são recusadas. */
public class SchemaMigrations(
    private val currentVersion: Int,
    private val steps: Map<Int, (JsonObject) -> JsonObject> = emptyMap(),
) {
    public fun migrate(document: JsonObject): JsonObject {
        var version = document["schemaVersion"]?.jsonPrimitive?.intOrNull
            ?: throw UnsupportedSchemaException("schemaVersion ausente")
        if (version > currentVersion) throw UnsupportedSchemaException("schema $version é mais novo que $currentVersion")
        var doc = document
        while (version < currentVersion) {
            val step = steps[version] ?: throw UnsupportedSchemaException("sem migração a partir de $version")
            version++
            doc = JsonObject(step(doc) + ("schemaVersion" to JsonPrimitive(version)))
        }
        return doc
    }
}
