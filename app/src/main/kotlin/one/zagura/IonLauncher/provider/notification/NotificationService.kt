package one.zagura.IonLauncher.provider.notification

import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.UserHandle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import one.zagura.IonLauncher.BuildConfig
import one.zagura.IonLauncher.data.media.MediaPlayerData
import one.zagura.IonLauncher.provider.UpdatingResource
import one.zagura.IonLauncher.ui.ionApplication

class NotificationService : NotificationListenerService() {

    override fun onCreate() {
        if (!hasPermission(applicationContext)) {
            stopSelf()
            return
        }
    }

    private fun activeSessionsCallback(controllers: MutableList<MediaController>?) {
        MediaObserver.onMediaControllersUpdated(applicationContext, controllers)
    }

    private val mediaSessionService by lazy { getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager }

    override fun onListenerConnected() {
        mediaSessionService.addOnActiveSessionsChangedListener(
            ::activeSessionsCallback,
            ComponentName(BuildConfig.APPLICATION_ID, NotificationService::class.java.name)
        )
        MediaObserver.updateMediaItem(applicationContext)
        TopNotificationProvider.update(activeNotifications, currentRanking)
    }

    override fun onListenerDisconnected() {
        mediaSessionService.removeOnActiveSessionsChangedListener(::activeSessionsCallback)
        activeSessionsCallback(null)
        TopNotificationProvider.update(emptyArray(), currentRanking)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap) =
        TopNotificationProvider.update(activeNotifications, rankingMap)

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap) =
        TopNotificationProvider.update(activeNotifications, rankingMap)

    override fun onNotificationRankingUpdate(rankingMap: RankingMap) =
        TopNotificationProvider.update(activeNotifications, rankingMap)

    override fun onNotificationChannelModified(
        pkg: String?,
        user: UserHandle?,
        channel: NotificationChannel?,
        modificationType: Int
    ) = TopNotificationProvider.update(activeNotifications, currentRanking)

    override fun onNotificationChannelGroupModified(
        pkg: String?,
        user: UserHandle?,
        group: NotificationChannelGroup?,
        modificationType: Int
    ) = TopNotificationProvider.update(activeNotifications, currentRanking)

    object MediaObserver : UpdatingResource<List<MediaPlayerData>>() {

        private val mediaItemsByPlayers = mutableMapOf<String, MediaPlayerData>()
        private val controllerCallbacks = mutableMapOf<String, MediaControllerCallback>()
        private val mediaItems get() = mediaItemsByPlayers.values.toList()
        override fun getResource() = mediaItems

        fun updateMediaItem(context: Context) {
            if (!hasPermission(context)) {
                return
            }

            if (!context.ionApplication.settings["media:show-card", true]) {
                clear()
                return
            }

            val msm = context.getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager
            onMediaControllersUpdated(
                context,
                msm.getActiveSessions(
                    ComponentName(BuildConfig.APPLICATION_ID, NotificationService::class.java.name)
                )
            )
        }

        fun onMediaControllersUpdated(
            context: Context,
            controllers: MutableList<MediaController>?
        ) {
            if (!context.ionApplication.settings["media:show-card", true]) {
                clear()
                return
            }

            val activeControllers = controllers.orEmpty()

            for (controller in activeControllers) {
                val callback =
                    controllerCallbacks.getOrPut(controller.packageName) {
                        MediaControllerCallback(context, controller).apply { register() }
                    }

                controllerCallbacks[controller.packageName] = callback

                callback.onMetadataChanged(controller.metadata)
            }

            val activePlayerPackages = activeControllers.map { it.packageName }.toSet()
            val inactive = controllerCallbacks.keys - activePlayerPackages
            inactive.forEach {
                controllerCallbacks[it]?.unregister()
                controllerCallbacks.remove(it)
                mediaItemsByPlayers.remove(it)
            }

            update()
        }

        private fun clear() {
            controllerCallbacks.values.forEach { it.unregister() }
            controllerCallbacks.clear()
            mediaItemsByPlayers.clear()
        }

        private fun update() =
            update(mediaItems)

        private class MediaControllerCallback(
            private val context: Context,
            private val controller: MediaController
        ) : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) {
                if (metadata != null) {
                    val newItem = MediaItemCreator.create(context, controller, metadata)
                    mediaItemsByPlayers[controller.packageName] = newItem
                }

                update()
            }

            override fun onPlaybackStateChanged(state: PlaybackState?) {
                update()
            }

            fun register() = controller.registerCallback(this)
            fun unregister() = controller.unregisterCallback(this)
        }
    }

    companion object {
        fun hasPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 &&
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }
}