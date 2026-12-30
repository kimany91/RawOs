package com.rawos.launcher

import android.content.ComponentName

/**
 * Google's own clean icons (Material Symbols) for the basic apps that phone makers draw
 * each in their own way: phone, camera, settings... Apps with a brand keep their logo.
 */
enum class Symbol(val drawable: Int, val color: Int, words: String) {
    // The first match wins: from the most precise word to the vaguest
    PHONE(R.drawable.sym_call, Tone.GREEN, "dialer|dialtacts|incallui|telephoneui|\\.phone\\b"),
    MESSAGES(R.drawable.sym_chat, Tone.BLUE, "messaging|\\.mms\\b|\\.sms\\b|conversations"),
    VOICE(R.drawable.sym_mic, Tone.RED, "voicenote|recorder|soundrecord|voicememo"),
    CONTACTS(R.drawable.sym_person, Tone.BLUE, "contacts"),
    CAMERA(R.drawable.sym_photo_camera, Tone.GREY, "camera|snapcam"),
    GALLERY(R.drawable.sym_photo_library, Tone.RED, "gallery|\\.photos?\\b|album"),
    CALENDAR(R.drawable.sym_calendar_month, Tone.BLUE, "calendar"),
    CLOCK(R.drawable.sym_schedule, Tone.BLUE, "clock|\\.alarm"),
    CALCULATOR(R.drawable.sym_calculate, Tone.GREEN, "calculator"),
    FILES(R.drawable.sym_folder, Tone.YELLOW, "myfiles|documentsui|filemanager|fileexplorer|\\.files?\\b"),
    BROWSER(R.drawable.sym_language, Tone.BLUE, "browser"),
    WEATHER(R.drawable.sym_partly_cloudy_day, Tone.YELLOW, "weather|daemonapp"),
    NOTES(R.drawable.sym_sticky_note_2, Tone.YELLOW, "\\.notes?\\b|notepad|\\.memo\\b"),
    REMINDER(R.drawable.sym_notifications, Tone.BLUE, "reminder"),
    MAIL(R.drawable.sym_mail, Tone.RED, "email|\\.mail\\b"),
    RADIO(R.drawable.sym_radio, Tone.RED, "\\.fm\\b|fmradio|\\.radio\\b"),
    MUSIC(R.drawable.sym_music_note, Tone.RED, "music"),
    VIDEO(R.drawable.sym_movie, Tone.RED, "video"),
    WALLET(R.drawable.sym_wallet, Tone.BLUE, "\\.spay|wallet"),
    THEMES(R.drawable.sym_palette, Tone.RED, "theme"),
    STORE(R.drawable.sym_local_mall, Tone.BLUE, "samsungapps|appstore|appmarket|\\.market\\b|mipicks"),
    HOUSE(R.drawable.sym_home, Tone.BLUE, "oneconnect|smarthome"),
    HEALTH(R.drawable.sym_ecg_heart, Tone.GREEN, "shealth|\\.health\\b"),
    TIPS(R.drawable.sym_lightbulb, Tone.YELLOW, "\\.tips\\b"),
    MEMBERS(R.drawable.sym_group, Tone.BLUE, "\\.voc\\b"),
    WATCH(R.drawable.sym_watch, Tone.GREY, "watchmanager|\\.wear"),
    NEWS(R.drawable.sym_newspaper, Tone.BLUE, "\\.spage|\\.news"),
    TRANSFER(R.drawable.sym_sync_alt, Tone.GREEN, "easymover|clonephone|backuprestore"),
    GAMES(R.drawable.sym_sports_esports, Tone.GREEN, "gamehome|gamelauncher|gamecenter"),
    FIND(R.drawable.sym_location_on, Tone.GREEN, "\\.fmm\\b|\\.find\\b|finddevice"),
    CARE(R.drawable.sym_verified_user, Tone.GREEN, "\\.lool\\b|securitycenter|phonemanager"),
    SIM(R.drawable.sym_sim_card, Tone.GREY, "\\.stk\\b|simtoolkit"),
    TRANSLATE(R.drawable.sym_translate, Tone.BLUE, "translat|interpreter"),
    COMPASS(R.drawable.sym_explore, Tone.RED, "compass"),
    LIGHT(R.drawable.sym_flashlight_on, Tone.YELLOW, "flashlight|torch"),
    DOWNLOADS(R.drawable.sym_download, Tone.GREEN, "downloads"),
    ASSISTANT(R.drawable.sym_kid_star, Tone.BLUE, "bixby|assistant"),
    SETTINGS(R.drawable.sym_settings, Tone.GREY, "settings"),
    ;

    private val pattern = Regex(words)

    companion object {
        /** Whoever builds the phone, as opposed to whoever writes apps for it. */
        private val maker = Regex(
            "(com\\.(samsung|sec|miui|xiaomi|mi|huawei|hihonor|oneplus|oppo|coloros|heytap|vivo|realme|motorola|sony|sonymobile|sonyericsson|asus|lge|htc|transsion|nothing|tcl|zte|lenovo|nokia|hmdglobal|fairphone|android)|org\\.(lineageos|codeaurora)|net\\.oneplus)\\..*",
        )
        /** Google makes some of the basic apps too. Its other apps have a brand. */
        private val google = Regex("com\\.google\\.android\\.(calendar|dialer|contacts|deskclock|calculator|googlecamera|apps\\.(messaging|weather|recorder))")

        fun of(c: ComponentName): Symbol? {
            val pkg = c.packageName.lowercase()
            // Chrome and the Play Store have good logos of their own
            if (!maker.matches(pkg) && !google.matches(pkg) || pkg == "com.android.chrome" || pkg == "com.android.vending") return null
            // One package can hold two apps, such as phone and contacts
            val activity = "." + c.className.lowercase().substringAfterLast('.')
            return entries.firstOrNull { it === PHONE && it.pattern.containsMatchIn(activity) } ?: entries.firstOrNull { it.pattern.containsMatchIn(pkg) }
        }
    }
}

/** Google's four colours, and its grey. */
private object Tone {
    const val BLUE = 0xFF4285F4.toInt()
    const val GREEN = 0xFF34A853.toInt()
    const val RED = 0xFFEA4335.toInt()
    const val YELLOW = 0xFFFBBC04.toInt()
    const val GREY = 0xFF5F6368.toInt()
}
