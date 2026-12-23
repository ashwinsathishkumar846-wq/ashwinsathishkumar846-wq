package com.dualcam.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.dualcam.core.speech.SpeechRecognitionEngine
import com.dualcam.data.AppDatabase
import com.dualcam.data.ScriptDao
import com.dualcam.data.SessionDao
import com.dualcam.speech.VoskEngine
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Qualifier
import javax.inject.Singleton

/** Lives as long as the process. Runs on the main thread; blocking work must switch dispatcher. */
@Qualifier annotation class AppScope

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton @AppScope
    fun scope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Provides @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, "dualcam.db").build()

    @Provides fun scripts(db: AppDatabase): ScriptDao = db.scripts()
    @Provides fun sessions(db: AppDatabase): SessionDao = db.sessions()

    @Provides @Singleton
    fun preferences(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("settings") }
}

@Module
@InstallIn(SingletonComponent::class)
interface SpeechModule {
    @Binds fun engine(impl: VoskEngine): SpeechRecognitionEngine
}
