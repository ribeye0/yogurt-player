package cc.onsei.yogurt.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal val genreMigration = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE work_genres (work_id TEXT NOT NULL, genre_id INTEGER NOT NULL, name TEXT NOT NULL,
            PRIMARY KEY(work_id, genre_id), FOREIGN KEY(work_id) REFERENCES works(id) ON DELETE CASCADE)""")
        db.execSQL("""CREATE TABLE genre_labels (genre_id INTEGER NOT NULL, locale TEXT NOT NULL, name TEXT NOT NULL,
            PRIMARY KEY(genre_id, locale))""")
        db.execSQL("""INSERT INTO work_genres SELECT work_id, genre_id, MIN(name) FROM work_tags
            WHERE category = '$DLSITE_GENRE' AND genre_id > 0 GROUP BY work_id, genre_id""")
        db.execSQL("""INSERT INTO genre_labels SELECT genre_id, metadata_locale, MIN(name)
            FROM work_genres JOIN works ON works.id = work_id WHERE metadata_locale IS NOT NULL
            GROUP BY genre_id, metadata_locale""")
        db.execSQL("""CREATE TABLE literal_tags (work_id TEXT NOT NULL, name TEXT NOT NULL, category TEXT NOT NULL,
            PRIMARY KEY(work_id, name, category), FOREIGN KEY(work_id) REFERENCES works(id) ON DELETE CASCADE)""")
        db.execSQL("""INSERT INTO literal_tags SELECT DISTINCT work_id, name, category FROM work_tags
            WHERE category != '$DLSITE_GENRE' OR genre_id = 0""")
        db.execSQL("DROP TABLE work_tags")
        db.execSQL("ALTER TABLE literal_tags RENAME TO work_tags")
        db.execSQL("CREATE INDEX index_work_tags_work_id ON work_tags(work_id)")
    }
}
