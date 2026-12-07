package de.tossolino.erna

import android.content.Context

/** Einstellungen je Widget (gespeichert auf dem Handy). */
object Prefs {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("erna", Context.MODE_PRIVATE)

    /** Transparenz des Widget-Hintergrunds in Prozent: 0 = deckend, 100 = ganz durchsichtig */
    fun transparency(ctx: Context, widgetId: Int): Int = sp(ctx).getInt("transparenz_$widgetId", 0)

    fun setTransparency(ctx: Context, widgetId: Int, value: Int) =
        sp(ctx).edit().putInt("transparenz_$widgetId", value.coerceIn(0, 100)).apply()

    fun remove(ctx: Context, widgetId: Int) = sp(ctx).edit().remove("transparenz_$widgetId").apply()

    // ----- Display aus (Tablet-App), Minuten seit Mitternacht; Voreinstellung 23:30–07:30 -----
    fun nightFrom(ctx: Context): Int = sp(ctx).getInt("nacht_von", 23 * 60 + 30)
    fun nightTo(ctx: Context): Int = sp(ctx).getInt("nacht_bis", 7 * 60 + 30)
    fun setNight(ctx: Context, from: Int, to: Int) = sp(ctx).edit().putInt("nacht_von", from).putInt("nacht_bis", to).apply()

    // ----- Updater: nicht in einer Schleife immer wieder fragen -----
    private const val RETRY_MS = 10 * 60 * 1000L          // nach einem Versuch 10 Minuten Ruhe
    private const val DECLINED_MS = 24 * 60 * 60 * 1000L  // nach "Abbrechen" einen Tag Ruhe

    /** Darf jetzt ein Update-Versuch für diese Version starten? */
    fun mayTryUpdate(ctx: Context, version: String): Boolean {
        val p = sp(ctx); val now = System.currentTimeMillis()
        if (now - p.getLong("update_try_at", 0) < RETRY_MS) return false
        if (p.getString("update_declined_version", "") == version && now - p.getLong("update_declined_at", 0) < DECLINED_MS) return false
        return true
    }
    fun markUpdateTried(ctx: Context) = sp(ctx).edit().putLong("update_try_at", System.currentTimeMillis()).apply()
    fun markUpdateDeclined(ctx: Context, version: String) = sp(ctx).edit()
        .putString("update_declined_version", version).putLong("update_declined_at", System.currentTimeMillis()).apply()
}
