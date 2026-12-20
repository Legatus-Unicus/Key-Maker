package app.keymaker

import android.app.Application
import android.content.ComponentCallbacks2

class KeyMakerApp : Application() {
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            val aggressive = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE
            Store.trimMemory(aggressive)
            T9Engine.trimSharedCaches(aggressive)
            EmojiCatalog.trimSearchCache(aggressive)
            GeminiTranslator.trimCache(aggressive)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        Store.trimMemory(aggressive = true)
        T9Engine.trimSharedCaches(aggressive = true)
        EmojiCatalog.trimSearchCache(aggressive = true)
        GeminiTranslator.trimCache(aggressive = true)
    }
}
