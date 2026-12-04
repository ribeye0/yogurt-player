package cc.onsei.yogurt.translation

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelDownloadLinkTest {
    @Test fun acceptsModelFilesFromBothMirrors() {
        val links = listOf(
            "https://huggingface.co/owner/model/resolve/main/file.bin",
            "https://modelscope.cn/models/owner/model/resolve/master/file.bin",
            "https://www.modelscope.cn/api/v1/models/owner/model/repo?Revision=master&FilePath=file.bin",
        )
        for (link in links) assertTrue(link, link.toHttpUrl().isModelDownloadLink())
    }

    @Test fun rejectsPagesAndUntrustedAddresses() {
        val links = listOf(
            "https://modelscope.cn/models/owner/model",
            "https://modelscope.cn/api/v1/models/owner/model/repo?Revision=master",
            "https://modelscope.cn.example.org/models/owner/model/resolve/master/file.bin",
            "http://modelscope.cn/models/owner/model/resolve/master/file.bin",
            "https://modelscope.cn@other.example/models/owner/model/resolve/master/file.bin",
        )
        for (link in links) assertFalse(link, link.toHttpUrl().isModelDownloadLink())
    }
}
