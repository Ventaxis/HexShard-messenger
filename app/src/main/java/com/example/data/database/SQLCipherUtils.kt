package com.example.data.database

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.sqlite.db.SupportSQLiteOpenHelper
import java.security.SecureRandom
import android.util.Base64
import net.zetetic.database.sqlcipher.SQLiteConnection
import net.zetetic.database.sqlcipher.SQLiteDatabaseHook
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

object SQLCipherUtils {
    private const val PREFS_NAME = "hexshard_db_prefs"
    private const val DB_KEY = "db_passphrase"

    /**
     * sqlcipher-android 4.22.0 (16 KB page-size aligned native library) does not
     * load its own JNI library: the app must load it before opening the database.
     * It is loaded when the Room helper is actually created (first real DB open,
     * see [createSupportFactory]) — not when the factory is constructed — so
     * JVM/Robolectric tests can build the database object without native code,
     * while a real device fails closed at the exact point native code is needed.
     */
    private fun ensureNativeLibraryLoaded() {
        System.loadLibrary("sqlcipher")
    }

    fun getPassphrase(context: Context): ByteArray {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        val sharedPreferences = EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

        var passphraseBase64 = sharedPreferences.getString(DB_KEY, null)
        if (passphraseBase64 == null) {
            val random = SecureRandom()
            val passphrase = ByteArray(32)
            random.nextBytes(passphrase)
            passphraseBase64 = Base64.encodeToString(passphrase, Base64.NO_WRAP)
            sharedPreferences.edit().putString(DB_KEY, passphraseBase64).apply()
        }
        return Base64.decode(passphraseBase64, Base64.NO_WRAP)
    }

    /**
     * Creates SQLCipher SupportFactory with memory security enabled and hardened crypto pragmas.
     */
    fun createSupportFactory(context: Context): SupportSQLiteOpenHelper.Factory {
        val passphrase = getPassphrase(context)
        val hook = object : SQLiteDatabaseHook {
            override fun preKey(connection: SQLiteConnection?) {}
            override fun postKey(connection: SQLiteConnection?) {
                // Harden memory security: overwrite memory buffers when cleared.
                // Existing databases keep their 4096 byte pages and 64000 KDF
                // iterations — changing either would make old databases unreadable.
                connection?.executeRaw("PRAGMA cipher_memory_security = ON;", null, null)
                connection?.executeRaw("PRAGMA cipher_page_size = 4096;", null, null)
                connection?.executeRaw("PRAGMA kdf_iter = 64000;", null, null)
            }
        }
        // enableWriteAheadLogging=false preserves the previous SupportFactory
        // default; the hook runs right after keying, exactly as before.
        val delegate = SupportOpenHelperFactory(passphrase, hook, false)
        return object : SupportSQLiteOpenHelper.Factory {
            override fun create(
                configuration: SupportSQLiteOpenHelper.Configuration
            ): SupportSQLiteOpenHelper {
                // Lazy native load: runs on the first actual database open only.
                ensureNativeLibraryLoaded()
                return delegate.create(configuration)
            }
        }
    }

    /**
     * Cryptographically destroys the stored database passphrase upon account deletion.
     */
    fun clearPassphrase(context: Context) {
        try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            val sharedPreferences = EncryptedSharedPreferences.create(
                context,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            sharedPreferences.edit().clear().commit()
        } catch (e: Exception) {
            timber.log.Timber.w(e, "Error destroying SQLCipher passphrase")
        }
    }
}

