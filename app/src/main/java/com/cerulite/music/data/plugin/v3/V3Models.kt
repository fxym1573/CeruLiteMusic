package com.cerulite.music.data.plugin.v3

data class V3IconDescriptor(
    val kind: String = "",
    val name: String = "",
    val resource: String = "",
)

data class V3ResourceDescriptor(
    val type: String = "",
    val value: String = "",
)

data class V3EnginesDescriptor(
    val hostApi: String = "",
    val logicRuntime: String = "",
)

data class V3EntryDescriptor(
    val logicModule: String = "",
    val shareModule: String = "",
    val shareConfigKeys: List<String> = emptyList(),
    val views: List<String> = emptyList(),
    val serverRuntime: String = "",
    val nativeModule: String = "",
)

data class V3ProviderDescriptor(
    val id: String,
    val name: String,
    val protocols: List<String> = emptyList(),
    val qualities: List<String> = emptyList(),
    val icon: V3IconDescriptor = V3IconDescriptor(),
    // wordLyrics：插件自行提供额外逐字歌词（如 lines[].words / rawLyrics），
    // 声明后宿主不再对该 provider 使用内建逐字歌词客户端。
    val capabilities: List<String> = emptyList(),
)

data class V3ActionDescriptor(
    val id: String,
    val title: String = "",
    val description: String = "",
)

data class V3ExampleDescriptor(
    val label: String = "",
    val value: String = "",
)

data class V3ImporterDescriptor(
    val id: String,
    val providerId: String = "",
    val title: String = "",
    val description: String = "",
    val placeholder: String = "",
    val instructions: List<String> = emptyList(),
    val examples: List<V3ExampleDescriptor> = emptyList(),
)

data class V3LyricConverterDescriptor(
    val id: String,
    val title: String = "",
    val formats: List<String> = emptyList(),
)

data class V3PermissionDescriptor(
    val key: String,
    val name: String = "",
    val scope: String = "",
    val reason: String = "",
    val optional: Boolean = false,
)

data class V3HomeSectionDescriptor(
    val id: String,
    val title: String = "",
    val kind: String = "",
    val providerIds: List<String> = emptyList(),
    val order: Int = 0,
    val icon: V3IconDescriptor = V3IconDescriptor(),
)

data class V3MenuDescriptor(
    val id: String,
    val slot: String = "",
    val title: String = "",
    val description: String = "",
    val commandId: String = "",
)

data class PluginDescriptor(
    val runtime: String = "v3",
    val id: String,
    val name: String,
    val version: String,
    val author: String = "",
    val description: String = "",
    val homepage: String = "",
    val manifestVersion: Int,
    val engines: V3EnginesDescriptor = V3EnginesDescriptor(),
    val entry: V3EntryDescriptor = V3EntryDescriptor(),
    val providers: List<V3ProviderDescriptor> = emptyList(),
    val actions: List<V3ActionDescriptor> = emptyList(),
    val importers: List<V3ImporterDescriptor> = emptyList(),
    val lyricConverters: List<V3LyricConverterDescriptor> = emptyList(),
    val permissions: List<V3PermissionDescriptor> = emptyList(),
    val configKeys: List<String> = emptyList(),
    val configDefaults: Map<String, String> = emptyMap(),
    val homeSections: List<V3HomeSectionDescriptor> = emptyList(),
    val menus: List<V3MenuDescriptor> = emptyList(),
    val resourceKeys: List<String> = emptyList(),
    val resources: Map<String, V3ResourceDescriptor> = emptyMap(),
    val moduleKeys: List<String> = emptyList(),
    val rawManifest: String = "",
)

val PluginDescriptor.providerIds: List<String>
    get() = providers.map { it.id }.distinct()
