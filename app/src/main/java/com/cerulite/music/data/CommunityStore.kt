package com.cerulite.music.data

import android.content.Context
import androidx.lifecycle.MutableLiveData
import org.json.JSONArray
import org.json.JSONObject

data class CommunityComment(
    val id: String,
    val author: String,
    val text: String,
    val createdAt: Long,
    val postId: String = "",
    val userId: String = "",
    val userAvatar: String? = null,
    val parentId: String? = null,
    val replyToUsername: String? = null,
    val likeCount: Int = 0,
    val liked: Boolean = false,
)

data class CommunityPost(
    val id: String,
    val author: String,
    val text: String,
    val songId: Long? = null,
    val songTitle: String? = null,
    val songArtist: String? = null,
    val createdAt: Long,
    val likeCount: Int = 0,
    val liked: Boolean = false,
    val comments: List<CommunityComment> = emptyList(),
    val mine: Boolean = true,
    val userId: String = "",
    val userAvatar: String? = null,
    val coverUrl: String? = null,
    val commentCount: Int = 0,
    val remote: Boolean = false,
)

object CommunityStore {
    val updated = MutableLiveData(0)

    private const val PREFS_NAME = "community_posts"
    private const val KEY_VERSION = "version"
    private const val KEY_POSTS = "posts"
    private const val VERSION = 1

    private val lock = Any()
    private val posts = mutableListOf<CommunityPost>()
    private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun ensureLoaded(context: Context) {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val p = prefs(context)
            if (p.getInt(KEY_VERSION, 0) != VERSION) return
            val raw = p.getString(KEY_POSTS, null) ?: return
            runCatching {
                val array = JSONArray(raw)
                for (index in 0 until array.length()) {
                    array.optJSONObject(index)?.let(::postFromJson)?.let { posts += it }
                }
            }
        }
    }

    fun posts(context: Context): List<CommunityPost> {
        ensureLoaded(context)
        return synchronized(lock) { posts.toList() }
    }

    fun add(context: Context, text: String, song: Song?): CommunityPost {
        ensureLoaded(context)
        val post = CommunityPost(
            id = System.currentTimeMillis().toString(),
            author = "我",
            text = text.trim(),
            songId = song?.id,
            songTitle = song?.title,
            songArtist = song?.artist,
            createdAt = System.currentTimeMillis(),
            mine = true,
        )
        synchronized(lock) {
            posts.add(0, post)
            persist(context)
        }
        notifyUpdated()
        return post
    }

    fun toggleLike(context: Context, postId: String) {
        ensureLoaded(context)
        synchronized(lock) {
            val index = posts.indexOfFirst { it.id == postId }
            if (index < 0) return@synchronized
            val post = posts[index]
            posts[index] = post.copy(
                liked = !post.liked,
                likeCount = (post.likeCount + if (post.liked) -1 else 1).coerceAtLeast(0),
            )
            persist(context)
        }
        notifyUpdated()
    }

    fun addComment(context: Context, postId: String, text: String) {
        ensureLoaded(context)
        val comment = CommunityComment(
            id = System.currentTimeMillis().toString(),
            author = "我",
            text = text.trim(),
            createdAt = System.currentTimeMillis(),
        )
        synchronized(lock) {
            val index = posts.indexOfFirst { it.id == postId }
            if (index < 0) return@synchronized
            val post = posts[index]
            posts[index] = post.copy(comments = post.comments + comment)
            persist(context)
        }
        notifyUpdated()
    }

    fun refresh() {
        notifyUpdated()
    }

    fun delete(context: Context, postId: String) {
        ensureLoaded(context)
        synchronized(lock) {
            posts.removeAll { it.id == postId }
            persist(context)
        }
        notifyUpdated()
    }

    private fun persist(context: Context) {
        val array = JSONArray()
        posts.forEach { array.put(postToJson(it)) }
        prefs(context).edit()
            .putInt(KEY_VERSION, VERSION)
            .putString(KEY_POSTS, array.toString())
            .apply()
    }

    private fun notifyUpdated() {
        updated.postValue((updated.value ?: 0) + 1)
    }

    private fun postToJson(post: CommunityPost): JSONObject = JSONObject().apply {
        put("id", post.id)
        put("author", post.author)
        put("text", post.text)
        putNullable("songId", post.songId)
        putNullable("songTitle", post.songTitle)
        putNullable("songArtist", post.songArtist)
        put("createdAt", post.createdAt)
        put("likeCount", post.likeCount)
        put("liked", post.liked)
        put("mine", post.mine)
        val comments = JSONArray()
        post.comments.forEach { comment ->
            comments.put(
                JSONObject().apply {
                    put("id", comment.id)
                    put("author", comment.author)
                    put("text", comment.text)
                    put("createdAt", comment.createdAt)
                },
            )
        }
        put("comments", comments)
    }

    private fun postFromJson(json: JSONObject): CommunityPost {
        val comments = json.optJSONArray("comments")
        val list = if (comments == null) {
            emptyList()
        } else {
            (0 until comments.length()).mapNotNull { index ->
                comments.optJSONObject(index)?.let { item ->
                    CommunityComment(
                        id = item.optString("id"),
                        author = item.optString("author"),
                        text = item.optString("text"),
                        createdAt = item.optLong("createdAt"),
                    )
                }
            }
        }
        return CommunityPost(
            id = json.optString("id"),
            author = json.optString("author"),
            text = json.optString("text"),
            songId = json.optNullableLong("songId"),
            songTitle = json.optNullableString("songTitle"),
            songArtist = json.optNullableString("songArtist"),
            createdAt = json.optLong("createdAt"),
            likeCount = json.optInt("likeCount"),
            liked = json.optBoolean("liked"),
            comments = list,
            mine = json.optBoolean("mine", true),
        )
    }

    private fun JSONObject.putNullable(key: String, value: Long?) {
        if (value == null) put(key, JSONObject.NULL) else put(key, value)
    }

    private fun JSONObject.putNullable(key: String, value: String?) {
        if (value == null) put(key, JSONObject.NULL) else put(key, value)
    }

    private fun JSONObject.optNullableLong(key: String): Long? =
        if (isNull(key)) null else optLong(key)

    private fun JSONObject.optNullableString(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
}
