package com.musicplayer.android.di

import android.app.Application
import com.musicplayer.android.core.audio.LocalAudioScanner
import com.musicplayer.android.core.audio.PlayerController
import com.musicplayer.android.core.audio.PlayerControllerImpl
import com.musicplayer.android.core.database.AppDatabase
import com.musicplayer.android.core.network.MusicApiService
import com.musicplayer.android.core.network.NetworkClient
import com.musicplayer.android.core.network.NetworkConnectivityObserver
import com.musicplayer.android.core.session.SessionManager

/**
 * Lightweight application-scoped dependency container holding shared singletons
 * (most importantly a single [PlayerController] shared between ViewModel and Overlay).
 */
class AppServices(private val application: Application) {

    val database: AppDatabase by lazy {
        AppDatabase.getDatabase(application)
    }

    val sessionManager: SessionManager by lazy {
        SessionManager.getInstance(application)
    }

    val playerController: PlayerController by lazy {
        PlayerControllerImpl(application)
    }

    val localAudioScanner: LocalAudioScanner by lazy {
        LocalAudioScanner(application)
    }

    val connectivityObserver: NetworkConnectivityObserver by lazy {
        NetworkConnectivityObserver(application)
    }

    fun createMainApiService(): MusicApiService = NetworkClient.createService(
        baseUrl = sessionManager.getBaseUrl(),
        context = application
    )
}
