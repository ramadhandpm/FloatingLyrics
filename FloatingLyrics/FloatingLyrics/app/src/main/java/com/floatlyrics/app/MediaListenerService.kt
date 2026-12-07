package com.floatlyrics.app

import android.service.notification.NotificationListenerService

/**
 * Service kosong. Fungsinya cuma bikin app ini punya "akses notifikasi",
 * dan izin itu yang dibutuhkan Android biar kita boleh baca media session
 * (judul, artis, posisi lagu) dari Spotify / YouTube Music.
 */
class MediaListenerService : NotificationListenerService()
