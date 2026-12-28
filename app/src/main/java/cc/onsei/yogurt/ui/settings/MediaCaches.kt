package cc.onsei.yogurt.ui.settings

import android.content.Context
import cc.onsei.yogurt.YogurtApplication
import coil.imageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Each cache owner removes its own entries. Active inference files remain under subtitle-inference. */
internal suspend fun clearMediaCaches(context: Context) {
    val images = context.imageLoader
    withContext(Dispatchers.IO) { images.diskCache?.clear() }
    withContext(Dispatchers.Main.immediate) {
        images.memoryCache?.clear()
        YogurtApplication.instance.dlsiteWeb.clearResourceCache(context)
    }
}
