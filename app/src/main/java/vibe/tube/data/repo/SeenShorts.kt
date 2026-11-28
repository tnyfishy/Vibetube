package vibe.tube.data.repo

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The shorts this device has already shown (stayed on screen a moment), kept across launches so the Shorts feed never
 * serves one again. Only the newest [LIMIT] are kept.
 */
@Singleton
class SeenShorts @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("seen_shorts", Context.MODE_PRIVATE)
    private val ids: LinkedHashSet<String> = LinkedHashSet(prefs.getString(KEY, "").orEmpty().split(',').filter { it.isNotBlank() })

    fun contains(id: String): Boolean = synchronized(ids) { id in ids }

    fun add(id: String) {
        val joined = synchronized(ids) {
            ids.remove(id)
            ids.add(id)
            while (ids.size > LIMIT) ids.remove(ids.first())
            ids.joinToString(",")
        }
        prefs.edit().putString(KEY, joined).apply()
    }

    private companion object {
        const val KEY = "ids"
        const val LIMIT = 3000
    }
}
