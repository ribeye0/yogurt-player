import cc.onsei.yogurt.dlsite.genres.DlsiteGenreIndex
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

fun main(args: Array<String>) {
    require(args.size <= 1) { "Expected at most one output path" }
    val path = Path.of(args.singleOrNull() ?: "app/src/main/assets/dlsite-genres.json").toAbsolutePath()
    val existing = if (Files.exists(path)) JsonParser.parseString(Files.readString(path)).asJsonArray else JsonArray()
    val index = DlsiteGenreIndex()
    val rows = existing.associateByTo(sortedMapOf()) { it.asJsonObject.get("id").asInt }
    for ((locale, key) in DlsiteGenreIndex.localeKeys) {
        val names = index.fetchLocale(locale)
        for ((id, name) in names) {
            val row = rows.getOrPut(id) { JsonObject().apply { addProperty("id", id) } }.asJsonObject
            val previous = row.get(key)?.asString
            if (previous != null && previous != name) {
                val aliases = row.getAsJsonArray("aliases") ?: JsonArray().also { row.add("aliases", it) }
                if (aliases.none { it.asString == previous }) aliases.add(previous)
            }
            row.addProperty(key, name)
        }
        println("$locale: ${names.size} official labels")
    }
    val json = GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(rows.values) + "\n"
    val temp = File.createTempFile("genres-", ".json", path.parent.toFile()).toPath()
    try {
        Files.writeString(temp, json)
        Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
    println("${rows.size} genres written to $path")
}
