package com.cerulite.music.data.plugin.v3

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

object V3DescriptorProjector {

    fun project(artifactJson: String): PluginDescriptor = try {
        val artifact = JSONObject(artifactJson)
        val manifest = artifact.optJSONObject("manifest")
            ?: throw IllegalArgumentException("插件缺少 exports.manifest")

        val manifestVersion = manifest.optInt("manifestVersion", -1)
        // 澜音 v2 与 ceru v3 的 manifest/activate 协议一致，仅版本号与声明字段不同。
        // v2 用 contributes.providers/commands，v3 用 provides.providers/actions，统一在此投影。
        if (manifestVersion != 2 && manifestVersion != 3) {
            throw IllegalArgumentException("只支持 v2/v3 插件，manifestVersion=$manifestVersion")
        }

        val enginesJson = manifest.optJSONObject("engines")
        val engines = V3EnginesDescriptor(
            hostApi = enginesJson?.optString("hostApi", "").orEmpty(),
            logicRuntime = enginesJson?.optString("logicRuntime", "").orEmpty(),
        )
        validateEngines(engines)

        val entryJson = manifest.optJSONObject("entry")
        val entry = parseEntry(entryJson)
        // v2 把 provider/command 声明放在 contributes 下，v3 放在 provides 下。
        val provides = manifest.optJSONObject("provides") ?: manifest.optJSONObject("contributes")
        val uses = manifest.optJSONObject("uses")
        val ui = manifest.optJSONObject("ui")

        val configObject = manifest.optJSONObject("config")
        val configKeys = linkedSetOf<String>()
        configKeys.addAll(entry.shareConfigKeys)
        configKeys.addAll(optStringArray(manifest, "configKeys"))
        configKeys.addAll(keys(configObject))
        val configDefaults = linkedMapOf<String, String>()
        configKeys.forEach { key ->
            val value = configObject?.opt(key) ?: manifest.opt(key)
            if (value != null && value != JSONObject.NULL && value !is JSONObject && value !is JSONArray) {
                configDefaults[key] = value.toString()
            }
        }

        PluginDescriptor(
            id = manifest.optString("id", "").ifBlank { "plugin_" + manifest.toString().hashCode() },
            name = manifest.optString("name", "").ifBlank { "未命名插件" },
            version = manifest.optString("version", "").ifBlank { "1.0.0" },
            author = manifest.optString("author", "").orEmpty(),
            description = manifest.optString("description", "").orEmpty(),
            homepage = manifest.optString("homepage", "").orEmpty(),
            manifestVersion = manifestVersion,
            engines = engines,
            entry = entry,
            providers = parseProviders(provides?.optJSONArray("providers")),
            actions = parseActions(provides?.optJSONArray("actions") ?: provides?.optJSONArray("commands")),
            importers = parseImporters(provides?.optJSONArray("importers")),
            lyricConverters = parseLyricConverters(provides?.optJSONArray("lyricConverters")),
            permissions = parsePermissions(uses?.optJSONArray("permissions")),
            configKeys = configKeys.toList(),
            configDefaults = configDefaults,
            homeSections = parseHomeSections(ui?.optJSONArray("homeSections")),
            menus = parseMenus(ui?.optJSONArray("menus")),
            resourceKeys = keys(artifact.optJSONObject("resources")),
            resources = parseResources(artifact.optJSONObject("resources")),
            moduleKeys = keys(artifact.optJSONObject("modules")),
            rawManifest = manifest.toString(),
        )
    } catch (e: IllegalArgumentException) {
        throw e
    } catch (e: JSONException) {
        throw IllegalArgumentException("插件 manifest JSON 格式错误", e)
    }

    private fun validateEngines(engines: V3EnginesDescriptor) {
        if (engines.hostApi.isNotBlank()) {
            val major = firstVersionNumber(engines.hostApi)
            // v2 插件声明 ^2.0.0，与 v3 共用同一套 provider/action 协议，一并放行。
            if (major != null && major != 2 && major != 3) {
                throw IllegalArgumentException("插件要求 hostApi=${engines.hostApi}，当前宿主只支持 v2/v3")
            }
        }
        if (engines.logicRuntime.isNotBlank() &&
            engines.logicRuntime.contains("@") &&
            !engines.logicRuntime.startsWith("ceru-js@", ignoreCase = true)
        ) {
            throw IllegalArgumentException("不支持的逻辑运行时：${engines.logicRuntime}")
        }
    }

    private fun parseEntry(json: JSONObject?): V3EntryDescriptor {
        if (json == null) return V3EntryDescriptor()
        val logic = json.optJSONObject("logic")
        val share = json.optJSONObject("share")
        val server = json.optJSONObject("server")
        val native = json.optJSONObject("native")
        val configKeys = linkedSetOf<String>()
        configKeys.addAll(optStringArray(logic, "configKeys"))
        configKeys.addAll(optStringArray(share, "configKeys"))
        configKeys.addAll(optStringArray(json, "configKeys"))

        return V3EntryDescriptor(
            logicModule = logic?.optString("module", "").orEmpty(),
            shareModule = share?.optString("module", "").orEmpty(),
            shareConfigKeys = configKeys.toList(),
            views = keysOrStringArray(json.opt("views")),
            serverRuntime = server?.optString("runtime", "").orEmpty(),
            nativeModule = native?.optString("module", "").orEmpty(),
        )
    }

    private fun parseProviders(array: JSONArray?): List<V3ProviderDescriptor> =
        objects(array).map { json ->
            V3ProviderDescriptor(
                id = json.optString("id", "").ifBlank { return@map null },
                name = json.optString("name", "").ifBlank { json.optString("id", "") },
                protocols = optStringArray(json, "protocols"),
                qualities = optStringArray(json, "qualities"),
                icon = parseIcon(json.opt("icon")),
                capabilities = optStringArray(json, "capabilities"),
            )
        }.filterNotNull()

    private fun parseActions(array: JSONArray?): List<V3ActionDescriptor> =
        objects(array).mapNotNull { json ->
            val id = json.optString("id", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            V3ActionDescriptor(
                id = id,
                title = json.optString("title", "").orEmpty(),
                description = json.optString("description", "").orEmpty(),
            )
        }

    private fun parseImporters(array: JSONArray?): List<V3ImporterDescriptor> =
        objects(array).mapNotNull { json ->
            val id = json.optString("id", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            V3ImporterDescriptor(
                id = id,
                providerId = json.optString("providerId", "").orEmpty(),
                title = json.optString("title", "").orEmpty(),
                description = json.optString("description", "").orEmpty(),
                placeholder = json.optString("placeholder", "").orEmpty(),
                instructions = optStringArray(json, "instructions"),
                examples = objects(json.optJSONArray("examples")).map { example ->
                    V3ExampleDescriptor(
                        label = example.optString("label", "").orEmpty(),
                        value = optExampleValue(example),
                    )
                },
            )
        }

    private fun parseLyricConverters(array: JSONArray?): List<V3LyricConverterDescriptor> =
        objects(array).mapNotNull { json ->
            val id = json.optString("id", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            V3LyricConverterDescriptor(
                id = id,
                title = json.optString("title", "").orEmpty(),
                formats = optStringArray(json, "formats"),
            )
        }

    private fun parsePermissions(array: JSONArray?): List<V3PermissionDescriptor> =
        objects(array).mapNotNull { json ->
            val key = json.optString("key", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            V3PermissionDescriptor(
                key = key,
                name = json.optString("name", "").ifBlank { key },
                scope = scopeText(json.opt("scope")),
                reason = json.optString("reason", "").orEmpty(),
                optional = json.optBoolean("optional", false),
            )
        }

    private fun parseHomeSections(array: JSONArray?): List<V3HomeSectionDescriptor> =
        objects(array).mapNotNull { json ->
            val id = json.optString("id", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            V3HomeSectionDescriptor(
                id = id,
                title = json.optString("title", "").orEmpty(),
                kind = json.optString("kind", "").orEmpty(),
                providerIds = optStringArray(json, "providerIds"),
                order = json.optInt("order", 0),
                icon = parseIcon(json.opt("icon")),
            )
        }

    private fun parseMenus(array: JSONArray?): List<V3MenuDescriptor> =
        objects(array).mapNotNull { json ->
            val id = json.optString("id", "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            V3MenuDescriptor(
                id = id,
                slot = json.optString("slot", "").orEmpty(),
                title = json.optString("title", "").orEmpty(),
                description = json.optString("description", "").orEmpty(),
                commandId = json.optString("commandId", "").orEmpty(),
            )
        }

    private fun parseResources(json: JSONObject?): Map<String, V3ResourceDescriptor> {
        if (json == null) return emptyMap()
        val result = linkedMapOf<String, V3ResourceDescriptor>()
        json.keys().forEach { key ->
            val entry = json.optJSONObject(key) ?: return@forEach
            result[key] = V3ResourceDescriptor(
                type = entry.optString("type", "").orEmpty(),
                value = entry.optString("value", "").orEmpty(),
            )
        }
        return result
    }

    private fun parseIcon(value: Any?): V3IconDescriptor = when (value) {
        is JSONObject -> V3IconDescriptor(
            kind = value.optString("kind", "").orEmpty(),
            name = value.optString("name", "").orEmpty(),
            resource = value.optString("resource", "").orEmpty(),
        )
        is String -> V3IconDescriptor(kind = value)
        else -> V3IconDescriptor()
    }

    private fun scopeText(value: Any?): String = when (value) {
        is String -> value
        is JSONObject -> value.optString("key", value.optString("id", "")).orEmpty()
        is JSONArray -> (0 until value.length()).mapNotNull { value.optString(it).takeIf { text -> text.isNotBlank() } }
            .joinToString(",")
        else -> ""
    }

    private fun keysOrStringArray(value: Any?): List<String> = when (value) {
        is JSONObject -> keys(value)
        is JSONArray -> (0 until value.length()).mapNotNull { value.optString(it).takeIf { text -> text.isNotBlank() } }
        is String -> listOf(value).filter { it.isNotBlank() }
        else -> emptyList()
    }

    private fun keys(json: JSONObject?): List<String> {
        if (json == null) return emptyList()
        val iterator = json.keys()
        val result = mutableListOf<String>()
        while (iterator.hasNext()) {
            result += iterator.next()
        }
        return result
    }

    private fun optStringArray(json: JSONObject?, key: String): List<String> {
        val array = json?.optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
    }

    private fun objects(array: JSONArray?): List<JSONObject> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    private fun optExampleValue(example: JSONObject): String {
        for (key in listOf("value", "url", "example", "content", "text", "input", "link", "sample")) {
            val value = example.optString(key, "").orEmpty()
            if (value.isNotBlank()) return value
        }
        // 兼容插件用非标准字段名存放示例值：取除 label 之外的第一个标量字段。
        val iterator = example.keys()
        while (iterator.hasNext()) {
            val key = iterator.next()
            if (key.equals("label", ignoreCase = true)) continue
            val value = example.opt(key) ?: continue
            if (value is JSONObject || value is JSONArray || value == JSONObject.NULL) continue
            val text = value.toString().trim()
            if (text.isNotBlank()) return text
        }
        return ""
    }

    private fun firstVersionNumber(value: String): Int? =
        Regex("\\d+").find(value)?.value?.toIntOrNull()
}
