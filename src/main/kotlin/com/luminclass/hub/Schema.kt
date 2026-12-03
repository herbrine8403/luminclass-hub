package com.luminclass.hub

/**
 * 表结构。
 *
 * 刻意不用 .sql 文件按分号切分——`CREATE TRIGGER ... BEGIN ...; END;` 内部就有分号，
 * 切开会得到一堆语法残片。这里一条语句一个字符串，整体交给 JDBC 编译。
 */
object Schema {

    val V1: List<String> = listOf(
        """
        CREATE TABLE IF NOT EXISTS meta (
          key   TEXT PRIMARY KEY,
          value TEXT NOT NULL
        )
        """.trimIndent(),

        """
        CREATE TABLE IF NOT EXISTS classes (
          id           TEXT PRIMARY KEY,
          name         TEXT NOT NULL,
          grade        TEXT,
          head_teacher TEXT,
          archived     INTEGER NOT NULL DEFAULT 0,
          created_at   TEXT NOT NULL
        )
        """.trimIndent(),

        """
        CREATE TABLE IF NOT EXISTS subjects (
          id    TEXT PRIMARY KEY,
          name  TEXT NOT NULL,
          color TEXT
        )
        """.trimIndent(),

        """
        CREATE TABLE IF NOT EXISTS lessons (
          id            TEXT PRIMARY KEY,
          class_id      TEXT NOT NULL,
          subject_id    TEXT,
          date          TEXT NOT NULL,
          period        INTEGER NOT NULL DEFAULT 0,
          start_at      TEXT,
          end_at        TEXT,
          state         TEXT NOT NULL DEFAULT 'TRANSCRIBED',
          speech_ms     INTEGER NOT NULL DEFAULT 0,
          summary       TEXT,
          summary_model TEXT,
          note          TEXT,
          device_id     TEXT,
          created_at    TEXT NOT NULL,
          updated_at    TEXT NOT NULL,
          deleted_at    TEXT
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_lessons_date ON lessons(date)",
        "CREATE INDEX IF NOT EXISTS idx_lessons_class_date ON lessons(class_id, date DESC)",
        "CREATE INDEX IF NOT EXISTS idx_lessons_subject ON lessons(subject_id, date DESC)",

        """
        CREATE TABLE IF NOT EXISTS segments (
          id        INTEGER PRIMARY KEY AUTOINCREMENT,
          lesson_id TEXT NOT NULL REFERENCES lessons(id) ON DELETE CASCADE,
          seq       INTEGER NOT NULL,
          start_ms  INTEGER NOT NULL,
          end_ms    INTEGER NOT NULL,
          text      TEXT NOT NULL,
          speaker   TEXT,
          edited    INTEGER NOT NULL DEFAULT 0
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_segments_lesson ON segments(lesson_id, seq)",

        // 中文检索：trigram 分词，不依赖外部分词库。注意查询串必须 ≥3 字符，2 字回退 LIKE。
        """
        CREATE VIRTUAL TABLE IF NOT EXISTS segments_fts USING fts5(
          text,
          content='segments',
          content_rowid='id',
          tokenize='trigram'
        )
        """.trimIndent(),

        """
        CREATE TRIGGER IF NOT EXISTS segments_ai AFTER INSERT ON segments BEGIN
          INSERT INTO segments_fts(rowid, text) VALUES (new.id, new.text);
        END
        """.trimIndent(),

        """
        CREATE TRIGGER IF NOT EXISTS segments_ad AFTER DELETE ON segments BEGIN
          INSERT INTO segments_fts(segments_fts, rowid, text) VALUES ('delete', old.id, old.text);
        END
        """.trimIndent(),

        """
        CREATE TRIGGER IF NOT EXISTS segments_au AFTER UPDATE ON segments BEGIN
          INSERT INTO segments_fts(segments_fts, rowid, text) VALUES ('delete', old.id, old.text);
          INSERT INTO segments_fts(rowid, text) VALUES (new.id, new.text);
        END
        """.trimIndent(),

        """
        CREATE TABLE IF NOT EXISTS shots (
          id        INTEGER PRIMARY KEY AUTOINCREMENT,
          lesson_id TEXT NOT NULL REFERENCES lessons(id) ON DELETE CASCADE,
          file      TEXT NOT NULL,
          at_ms     INTEGER NOT NULL,
          hash      TEXT
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_shots_lesson ON shots(lesson_id, at_ms)",
        "CREATE UNIQUE INDEX IF NOT EXISTS idx_shots_uniq ON shots(lesson_id, file)",

        """
        CREATE TABLE IF NOT EXISTS marks (
          id         TEXT PRIMARY KEY,
          lesson_id  TEXT NOT NULL REFERENCES lessons(id) ON DELETE CASCADE,
          at_ms      INTEGER NOT NULL,
          kind       TEXT NOT NULL,
          text       TEXT,
          created_at TEXT NOT NULL
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_marks_lesson ON marks(lesson_id, at_ms)",

        "CREATE TABLE IF NOT EXISTS tags (id TEXT PRIMARY KEY, name TEXT NOT NULL UNIQUE, color TEXT)",
        """
        CREATE TABLE IF NOT EXISTS lesson_tags (
          lesson_id TEXT NOT NULL REFERENCES lessons(id) ON DELETE CASCADE,
          tag_id    TEXT NOT NULL REFERENCES tags(id) ON DELETE CASCADE,
          PRIMARY KEY (lesson_id, tag_id)
        )
        """.trimIndent(),

        """
        CREATE TABLE IF NOT EXISTS students (
          id       TEXT PRIMARY KEY,
          class_id TEXT NOT NULL,
          name     TEXT NOT NULL,
          seat     INTEGER
        )
        """.trimIndent(),

        """
        CREATE TABLE IF NOT EXISTS digests (
          id           TEXT PRIMARY KEY,
          scope        TEXT NOT NULL,
          class_id     TEXT,
          subject_id   TEXT,
          period_start TEXT NOT NULL,
          period_end   TEXT NOT NULL,
          text         TEXT NOT NULL,
          model        TEXT NOT NULL,
          created_at   TEXT NOT NULL,
          UNIQUE(scope, class_id, subject_id, period_start)
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_digests_period ON digests(scope, period_start DESC)",

        """
        CREATE TABLE IF NOT EXISTS assignments (
          id         TEXT PRIMARY KEY,
          lesson_id  TEXT REFERENCES lessons(id) ON DELETE SET NULL,
          class_id   TEXT NOT NULL,
          subject_id TEXT,
          due_date   TEXT,
          text       TEXT NOT NULL,
          source     TEXT NOT NULL DEFAULT 'manual',
          done       INTEGER NOT NULL DEFAULT 0,
          created_at TEXT NOT NULL
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_assignments_due ON assignments(due_date, done)",

        """
        CREATE TABLE IF NOT EXISTS jobs (
          id          TEXT PRIMARY KEY,
          kind        TEXT NOT NULL,
          target_id   TEXT,
          payload     TEXT,
          state       TEXT NOT NULL,
          progress    INTEGER NOT NULL DEFAULT 0,
          message     TEXT,
          attempts    INTEGER NOT NULL DEFAULT 0,
          error       TEXT,
          created_at  TEXT NOT NULL,
          started_at  TEXT,
          finished_at TEXT
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_jobs_state ON jobs(state, created_at)",

        """
        CREATE TABLE IF NOT EXISTS shares (
          id            TEXT PRIMARY KEY,
          token         TEXT NOT NULL UNIQUE,
          scope         TEXT NOT NULL,
          ref_id        TEXT,
          title         TEXT,
          expires_at    TEXT,
          password_hash TEXT,
          hits          INTEGER NOT NULL DEFAULT 0,
          last_hit_at   TEXT,
          created_at    TEXT NOT NULL
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS idx_shares_token ON shares(token)",

        """
        CREATE TABLE IF NOT EXISTS devices (
          id           TEXT PRIMARY KEY,
          name         TEXT,
          platform     TEXT,
          token_hash   TEXT NOT NULL,
          last_seen_at TEXT,
          revoked      INTEGER NOT NULL DEFAULT 0,
          created_at   TEXT NOT NULL
        )
        """.trimIndent(),

        """
        CREATE TABLE IF NOT EXISTS audit (
          id     INTEGER PRIMARY KEY AUTOINCREMENT,
          at     TEXT NOT NULL,
          actor  TEXT,
          action TEXT NOT NULL,
          target TEXT,
          ip     TEXT
        )
        """.trimIndent(),

        """
        CREATE TABLE IF NOT EXISTS settings (
          key        TEXT PRIMARY KEY,
          value      TEXT NOT NULL,
          updated_at TEXT NOT NULL
        )
        """.trimIndent()
    )

    /**
     * v2：分享链接增加「是否附带完整实录」。
     *
     * 单独一个版本而不是改 V1，是因为 V1 已经在用户手机上跑过了——
     * 改历史迁移等于让老库永远缺这一列。
     */
    val V2: List<String> = listOf(
        "ALTER TABLE shares ADD COLUMN include_transcript INTEGER NOT NULL DEFAULT 0",
        "CREATE INDEX IF NOT EXISTS idx_shares_created ON shares(created_at DESC)"
    )

    /** 每个版本对应的语句列表；下标即版本号。 */
    val migrations: List<List<String>> = listOf(V1, V2)
}
