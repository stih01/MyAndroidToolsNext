package myandroidtools.next.core.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import myandroidtools.next.core.model.ComponentEntry

class DBHelper private constructor(context: Context?) :
    SQLiteOpenHelper(context?.applicationContext ?: context, DB_NAME, null, DB_VERSION) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS apps (_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "app_name TEXT,package_name TEXT,is_system INTEGER)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS receiver (_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "app_name TEXT,package_name TEXT,class_name TEXT,all_actions TEXT,enabled INTEGER,enabled_in_manifest INTEGER DEFAULT 1,UNIQUE(package_name,class_name) ON CONFLICT IGNORE)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS \"action\" (_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "action_name TEXT,UNIQUE(action_name) ON CONFLICT IGNORE)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS a_r (_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "action_id INTEGER,receiver_id INTEGER,FOREIGN KEY(action_id) REFERENCES \"action\"(_id),FOREIGN KEY(receiver_id) REFERENCES receiver(_id))"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS uninstalled ( packageName TEXT PRIMARY KEY," +
                    "appName TEXT,icon BLOB,sourcePath TEXT,backupPath TEXT,time LONG)"
        )
        db.execSQL("CREATE TABLE IF NOT EXISTS app_manage (packageName TEXT PRIMARY KEY,appName TEXT,sourcePath TEXT,time LONG,enabled INTEGER)")
        db.execSQL("CREATE TABLE IF NOT EXISTS app_history (packageName TEXT PRIMARY KEY,d_time LONG,e_time LONG)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
        if (oldVersion < 11) {
            try {
                db.execSQL("ALTER TABLE receiver ADD COLUMN enabled_in_manifest INTEGER DEFAULT 1")
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        const val ACTION_TABLE_NAME: String = "action"
        const val RECEIVER_TABLE_NAME: String = "receiver"
        const val A_R_TABLE_NAME: String = "a_r"
        const val APPS_TABLE_NAME: String = "apps"

        @JvmField
        val RECEIVER_TABLE_COLUMNS: Array<String?> = arrayOf(
            "_id", "app_name",
            "package_name", "class_name", "all_actions", "enabled", "enabled_in_manifest"
        )

        @JvmField
        val A_R_TABLE_COLUMNS: Array<String?> = arrayOf(
            "_id", "action_id",
            "receiver_id"
        )

        @JvmField
        val APPS_TABLE_COLUMNS: Array<String?> = arrayOf(
            "_id", "app_name",
            "package_name", "is_system"
        )
        private const val DB_NAME = "actions.db"
        private const val DB_VERSION = 11
        private var instance: DBHelper? = null

        @JvmStatic
        @Synchronized
        fun getInstance(context: Context?): DBHelper {
            if (instance == null) {
                instance = DBHelper(context?.applicationContext ?: context)
            }
            return instance!!
        }

        @JvmStatic
        fun updateReceiver(entry: ComponentEntry, db: SQLiteDatabase) {
            updateReceiver(entry.packageName, entry.className, entry.enabled, db)
        }

        @JvmStatic
        fun updateReceiver(
            packageName: String?,
            className: String?,
            enabled: Boolean,
            db: SQLiteDatabase
        ) {
            val values = ContentValues()
            values.put(RECEIVER_TABLE_COLUMNS[5], if (enabled) 1 else 0)
            db.update(
                RECEIVER_TABLE_NAME,
                values,
                "class_name=? and package_name=?",
                arrayOf(className, packageName)
            )
        }
    }
}
