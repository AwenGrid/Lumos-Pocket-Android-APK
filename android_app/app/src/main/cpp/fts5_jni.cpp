#include <jni.h>
#include <android/log.h>
#include <cstdio>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#include "sqlite3.h"

#define FTS_LOG_TAG "LumosFts5JNI"
#define FTS_LOGI(...) __android_log_print(ANDROID_LOG_INFO, FTS_LOG_TAG, __VA_ARGS__)
#define FTS_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, FTS_LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_db_mutex;
sqlite3 * g_pack_db = nullptr;
sqlite3 * g_priv_db = nullptr;

std::string json_escape(const char * s) {
    if (!s) return "";
    std::string out;
    for (const unsigned char * p = reinterpret_cast<const unsigned char *>(s); *p; ++p) {
        unsigned char c = *p;
        switch (c) {
            case '"':  out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b";  break;
            case '\f': out += "\\f";  break;
            case '\n': out += "\\n";  break;
            case '\r': out += "\\r";  break;
            case '\t': out += "\\t";  break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out += static_cast<char>(c);
                }
        }
    }
    return out;
}

std::string col_text(sqlite3_stmt * stmt, int col) {
    const unsigned char * t = sqlite3_column_text(stmt, col);
    return t ? reinterpret_cast<const char *>(t) : "";
}
} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_awengrid_lumospocket_core_SqliteFts5Native_nativeSqliteVersion(JNIEnv * env, jobject) {
    return env->NewStringUTF(sqlite3_libversion());
}

JNIEXPORT jboolean JNICALL
Java_com_awengrid_lumospocket_core_SqliteFts5Native_nativeOpenPrivate(JNIEnv * env, jobject, jstring jPath) {
    std::lock_guard<std::mutex> lock(g_db_mutex);
    if (g_priv_db) {
        sqlite3_close(g_priv_db);
        g_priv_db = nullptr;
    }
    const char * path = env->GetStringUTFChars(jPath, nullptr);
    if (!path) return JNI_FALSE;
    int rc = sqlite3_open_v2(path, &g_priv_db, SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE | SQLITE_OPEN_FULLMUTEX, nullptr);
    env->ReleaseStringUTFChars(jPath, path);
    if (rc != SQLITE_OK || !g_priv_db) {
        FTS_LOGE("Failed to open private DB: %s", g_priv_db ? sqlite3_errmsg(g_priv_db) : "OOM");
        if (g_priv_db) { sqlite3_close(g_priv_db); g_priv_db = nullptr; }
        return JNI_FALSE;
    }

    const char * ddl =
        "CREATE VIRTUAL TABLE IF NOT EXISTS private_mobile_fts "
        "USING fts5(note_id UNINDEXED, created_ts UNINDEXED, lens UNINDEXED, text, meta_json UNINDEXED, tokenize='unicode61');";
    char * err = nullptr;
    rc = sqlite3_exec(g_priv_db, ddl, nullptr, nullptr, &err);
    if (rc != SQLITE_OK) {
        FTS_LOGE("Failed to create private_mobile_fts: %s", err ? err : "unknown");
        if (err) sqlite3_free(err);
        return JNI_FALSE;
    }
    FTS_LOGI("Private FTS5 DB ready (SQLite %s).", sqlite3_libversion());
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_awengrid_lumospocket_core_SqliteFts5Native_nativeOpenPack(JNIEnv * env, jobject, jstring jPath) {
    std::lock_guard<std::mutex> lock(g_db_mutex);
    if (g_pack_db) {
        sqlite3_close(g_pack_db);
        g_pack_db = nullptr;
    }
    const char * path = env->GetStringUTFChars(jPath, nullptr);
    if (!path) return JNI_FALSE;
    int rc = sqlite3_open_v2(path, &g_pack_db, SQLITE_OPEN_READONLY | SQLITE_OPEN_FULLMUTEX, nullptr);
    env->ReleaseStringUTFChars(jPath, path);
    if (rc != SQLITE_OK || !g_pack_db) {
        FTS_LOGE("Failed to open pack DB: %s", g_pack_db ? sqlite3_errmsg(g_pack_db) : "OOM");
        if (g_pack_db) { sqlite3_close(g_pack_db); g_pack_db = nullptr; }
        return JNI_FALSE;
    }
    FTS_LOGI("Opened FTS5 knowledge pack successfully.");
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_awengrid_lumospocket_core_SqliteFts5Native_nativeClosePack(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_db_mutex);
    if (g_pack_db) {
        sqlite3_close(g_pack_db);
        g_pack_db = nullptr;
    }
}

JNIEXPORT void JNICALL
Java_com_awengrid_lumospocket_core_SqliteFts5Native_nativeCloseAll(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_db_mutex);
    if (g_pack_db) { sqlite3_close(g_pack_db); g_pack_db = nullptr; }
    if (g_priv_db) { sqlite3_close(g_priv_db); g_priv_db = nullptr; }
}

JNIEXPORT jstring JNICALL
Java_com_awengrid_lumospocket_core_SqliteFts5Native_nativeGetStatsJson(JNIEnv * env, jobject) {
    std::lock_guard<std::mutex> lock(g_db_mutex);
    std::ostringstream oss;
    oss << "{\"sqlite_version\":\"" << sqlite3_libversion() << "\",\"sector_counts\":{";
    bool first = true;
    if (g_pack_db) {
        sqlite3_stmt * stmt = nullptr;
        if (sqlite3_prepare_v2(g_pack_db, "SELECT sector, indexed_count FROM sector_counts", -1, &stmt, nullptr) == SQLITE_OK) {
            while (sqlite3_step(stmt) == SQLITE_ROW) {
                if (!first) oss << ",";
                first = false;
                oss << "\"" << json_escape(col_text(stmt, 0).c_str()) << "\":" << sqlite3_column_int(stmt, 1);
            }
            sqlite3_finalize(stmt);
        }
    }
    int priv_count = 0;
    if (g_priv_db) {
        sqlite3_stmt * stmt = nullptr;
        if (sqlite3_prepare_v2(g_priv_db, "SELECT COUNT(*) FROM private_mobile_fts", -1, &stmt, nullptr) == SQLITE_OK) {
            if (sqlite3_step(stmt) == SQLITE_ROW) priv_count = sqlite3_column_int(stmt, 0);
            sqlite3_finalize(stmt);
        }
    }
    oss << "},\"private_count\":" << priv_count << "}";
    return env->NewStringUTF(oss.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_awengrid_lumospocket_core_SqliteFts5Native_nativeSearchPackJson(
        JNIEnv * env, jobject, jstring jExpr, jstring jSector, jint topK) {
    std::lock_guard<std::mutex> lock(g_db_mutex);
    if (!g_pack_db) return env->NewStringUTF("[]");

    const char * expr_c = env->GetStringUTFChars(jExpr, nullptr);
    const char * sec_c = jSector ? env->GetStringUTFChars(jSector, nullptr) : nullptr;
    std::string expr(expr_c ? expr_c : "");
    std::string sector(sec_c ? sec_c : "");
    if (expr_c) env->ReleaseStringUTFChars(jExpr, expr_c);
    if (sec_c) env->ReleaseStringUTFChars(jSector, sec_c);

    if (expr.empty()) return env->NewStringUTF("[]");

    bool filter_sec = (!sector.empty() && sector != "all");
    const char * sql = filter_sec
        ? "SELECT sector, ledger_idx, text, meta_json, bm25(memory_fts) AS rscore FROM memory_fts WHERE memory_fts MATCH ? AND sector = ? ORDER BY rscore ASC LIMIT ?"
        : "SELECT sector, ledger_idx, text, meta_json, bm25(memory_fts) AS rscore FROM memory_fts WHERE memory_fts MATCH ? ORDER BY rscore ASC LIMIT ?";

    sqlite3_stmt * stmt = nullptr;
    if (sqlite3_prepare_v2(g_pack_db, sql, -1, &stmt, nullptr) != SQLITE_OK) {
        FTS_LOGE("Pack search prepare error: %s", sqlite3_errmsg(g_pack_db));
        return env->NewStringUTF("[]");
    }
    sqlite3_bind_text(stmt, 1, expr.c_str(), -1, SQLITE_TRANSIENT);
    if (filter_sec) {
        sqlite3_bind_text(stmt, 2, sector.c_str(), -1, SQLITE_TRANSIENT);
        sqlite3_bind_int(stmt, 3, topK);
    } else {
        sqlite3_bind_int(stmt, 2, topK);
    }

    std::ostringstream oss;
    oss << "[";
    bool first = true;
    while (sqlite3_step(stmt) == SQLITE_ROW) {
        if (!first) oss << ",";
        first = false;
        oss << "{\"sector\":\"" << json_escape(col_text(stmt, 0).c_str())
            << "\",\"idx\":\"" << json_escape(col_text(stmt, 1).c_str())
            << "\",\"text\":\"" << json_escape(col_text(stmt, 2).c_str())
            << "\",\"meta\":\"" << json_escape(col_text(stmt, 3).c_str())
            << "\",\"bm25\":" << sqlite3_column_double(stmt, 4) << "}";
    }
    oss << "]";
    sqlite3_finalize(stmt);
    return env->NewStringUTF(oss.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_awengrid_lumospocket_core_SqliteFts5Native_nativeSearchPrivateJson(
        JNIEnv * env, jobject, jstring jExpr, jint topK) {
    std::lock_guard<std::mutex> lock(g_db_mutex);
    if (!g_priv_db) return env->NewStringUTF("[]");
    const char * expr_c = env->GetStringUTFChars(jExpr, nullptr);
    std::string expr(expr_c ? expr_c : "");
    if (expr_c) env->ReleaseStringUTFChars(jExpr, expr_c);
    if (expr.empty()) return env->NewStringUTF("[]");

    const char * sql =
        "SELECT note_id, text, meta_json, bm25(private_mobile_fts) AS rscore "
        "FROM private_mobile_fts WHERE private_mobile_fts MATCH ? ORDER BY rscore ASC LIMIT ?";
    sqlite3_stmt * stmt = nullptr;
    if (sqlite3_prepare_v2(g_priv_db, sql, -1, &stmt, nullptr) != SQLITE_OK) {
        return env->NewStringUTF("[]");
    }
    sqlite3_bind_text(stmt, 1, expr.c_str(), -1, SQLITE_TRANSIENT);
    sqlite3_bind_int(stmt, 2, topK);

    std::ostringstream oss;
    oss << "[";
    bool first = true;
    while (sqlite3_step(stmt) == SQLITE_ROW) {
        if (!first) oss << ",";
        first = false;
        oss << "{\"sector\":\"private_mobile\",\"idx\":\"" << json_escape(col_text(stmt, 0).c_str())
            << "\",\"text\":\"" << json_escape(col_text(stmt, 1).c_str())
            << "\",\"meta\":\"" << json_escape(col_text(stmt, 2).c_str())
            << "\",\"bm25\":" << sqlite3_column_double(stmt, 3) << "}";
    }
    oss << "]";
    sqlite3_finalize(stmt);
    return env->NewStringUTF(oss.str().c_str());
}

JNIEXPORT jstring JNICALL
Java_com_awengrid_lumospocket_core_SqliteFts5Native_nativeSampleRandomJson(JNIEnv * env, jobject, jint limit) {
    std::lock_guard<std::mutex> lock(g_db_mutex);
    if (!g_pack_db) return env->NewStringUTF("[]");
    const char * sql = "SELECT sector, ledger_idx, text, meta_json FROM memory_fts ORDER BY RANDOM() LIMIT ?";
    sqlite3_stmt * stmt = nullptr;
    if (sqlite3_prepare_v2(g_pack_db, sql, -1, &stmt, nullptr) != SQLITE_OK) {
        return env->NewStringUTF("[]");
    }
    sqlite3_bind_int(stmt, 1, limit);
    std::ostringstream oss;
    oss << "[";
    bool first = true;
    while (sqlite3_step(stmt) == SQLITE_ROW) {
        if (!first) oss << ",";
        first = false;
        oss << "{\"sector\":\"" << json_escape(col_text(stmt, 0).c_str())
            << "\",\"idx\":\"" << json_escape(col_text(stmt, 1).c_str())
            << "\",\"text\":\"" << json_escape(col_text(stmt, 2).c_str())
            << "\",\"meta\":\"" << json_escape(col_text(stmt, 3).c_str())
            << "\",\"bm25\":0.0}";
    }
    oss << "]";
    sqlite3_finalize(stmt);
    return env->NewStringUTF(oss.str().c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_awengrid_lumospocket_core_SqliteFts5Native_nativeAddPrivateNote(
        JNIEnv * env, jobject, jstring jId, jstring jTs, jstring jLens, jstring jText, jstring jMeta) {
    std::lock_guard<std::mutex> lock(g_db_mutex);
    if (!g_priv_db) return JNI_FALSE;
    const char * sql = "INSERT INTO private_mobile_fts (note_id, created_ts, lens, text, meta_json) VALUES (?, ?, ?, ?, ?)";
    sqlite3_stmt * stmt = nullptr;
    if (sqlite3_prepare_v2(g_priv_db, sql, -1, &stmt, nullptr) != SQLITE_OK) return JNI_FALSE;

    const char * cId = env->GetStringUTFChars(jId, nullptr);
    const char * cTs = env->GetStringUTFChars(jTs, nullptr);
    const char * cLens = env->GetStringUTFChars(jLens, nullptr);
    const char * cText = env->GetStringUTFChars(jText, nullptr);
    const char * cMeta = env->GetStringUTFChars(jMeta, nullptr);

    sqlite3_bind_text(stmt, 1, cId ? cId : "", -1, SQLITE_TRANSIENT);
    sqlite3_bind_text(stmt, 2, cTs ? cTs : "", -1, SQLITE_TRANSIENT);
    sqlite3_bind_text(stmt, 3, cLens ? cLens : "", -1, SQLITE_TRANSIENT);
    sqlite3_bind_text(stmt, 4, cText ? cText : "", -1, SQLITE_TRANSIENT);
    sqlite3_bind_text(stmt, 5, cMeta ? cMeta : "{}", -1, SQLITE_TRANSIENT);

    int rc = sqlite3_step(stmt);
    sqlite3_finalize(stmt);

    if (cId) env->ReleaseStringUTFChars(jId, cId);
    if (cTs) env->ReleaseStringUTFChars(jTs, cTs);
    if (cLens) env->ReleaseStringUTFChars(jLens, cLens);
    if (cText) env->ReleaseStringUTFChars(jText, cText);
    if (cMeta) env->ReleaseStringUTFChars(jMeta, cMeta);
    return (rc == SQLITE_DONE) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_awengrid_lumospocket_core_SqliteFts5Native_nativeCompactPrivate(JNIEnv *, jobject, jint keepRecent) {
    std::lock_guard<std::mutex> lock(g_db_mutex);
    if (!g_priv_db) return 0;
    std::vector<sqlite3_int64> rids;
    sqlite3_stmt * stmt = nullptr;
    if (sqlite3_prepare_v2(g_priv_db, "SELECT rowid FROM private_mobile_fts ORDER BY CAST(created_ts AS REAL) DESC", -1, &stmt, nullptr) == SQLITE_OK) {
        while (sqlite3_step(stmt) == SQLITE_ROW) rids.push_back(sqlite3_column_int64(stmt, 0));
        sqlite3_finalize(stmt);
    }
    if (static_cast<int>(rids.size()) <= keepRecent) return 0;
    int deleted = 0;
    sqlite3_exec(g_priv_db, "BEGIN TRANSACTION;", nullptr, nullptr, nullptr);
    sqlite3_stmt * del = nullptr;
    if (sqlite3_prepare_v2(g_priv_db, "DELETE FROM private_mobile_fts WHERE rowid = ?", -1, &del, nullptr) == SQLITE_OK) {
        for (size_t i = static_cast<size_t>(keepRecent); i < rids.size(); ++i) {
            sqlite3_reset(del);
            sqlite3_bind_int64(del, 1, rids[i]);
            if (sqlite3_step(del) == SQLITE_DONE) deleted++;
        }
        sqlite3_finalize(del);
    }
    sqlite3_exec(g_priv_db, "COMMIT;", nullptr, nullptr, nullptr);
    return deleted;
}

JNIEXPORT jstring JNICALL
Java_com_awengrid_lumospocket_core_SqliteFts5Native_nativeListPrivateNotesJson(JNIEnv * env, jobject, jint limit) {
    std::lock_guard<std::mutex> lock(g_db_mutex);
    if (!g_priv_db) return env->NewStringUTF("[]");
    const char * sql =
        "SELECT note_id, created_ts, lens, text, meta_json "
        "FROM private_mobile_fts ORDER BY CAST(created_ts AS REAL) DESC LIMIT ?";
    sqlite3_stmt * stmt = nullptr;
    if (sqlite3_prepare_v2(g_priv_db, sql, -1, &stmt, nullptr) != SQLITE_OK) {
        return env->NewStringUTF("[]");
    }
    sqlite3_bind_int(stmt, 1, limit > 0 ? limit : 50);
    std::ostringstream oss;
    oss << "[";
    bool first = true;
    while (sqlite3_step(stmt) == SQLITE_ROW) {
        if (!first) oss << ",";
        first = false;
        oss << "{\"note_id\":\"" << json_escape(col_text(stmt, 0).c_str())
            << "\",\"created_ts\":\"" << json_escape(col_text(stmt, 1).c_str())
            << "\",\"lens\":\"" << json_escape(col_text(stmt, 2).c_str())
            << "\",\"text\":\"" << json_escape(col_text(stmt, 3).c_str())
            << "\",\"meta\":\"" << json_escape(col_text(stmt, 4).c_str()) << "\"}";
    }
    oss << "]";
    sqlite3_finalize(stmt);
    return env->NewStringUTF(oss.str().c_str());
}

} // extern "C"
