package com.example.antigravitylimits

import androidx.datastore.core.DataStore
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import okio.FileSystem
import okio.Path.Companion.toPath
import java.io.File

/** Uses OkioStorage for JVM tests to avoid Windows FileStorage rename-over-existing behavior. */
internal object TestPreferencesDataStore {
    fun create(file: File): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            storage = OkioStorage(
                fileSystem = FileSystem.SYSTEM,
                serializer = PreferencesSerializer,
            ) {
                file.absolutePath.toPath()
            }
        )
}
