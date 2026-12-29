package io.github.zvulpi.glasschutz.dienst

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import io.github.zvulpi.glasschutz.Lage
import io.github.zvulpi.glasschutz.MainActivity
import io.github.zvulpi.glasschutz.R
import io.github.zvulpi.glasschutz.Zustand
import java.text.DateFormat
import java.util.Date

object Hinweise {
    const val ID_DIENST = 1
    private const val STILL = "dienst"
    private const val INFO = "info"

    private fun nm(c: Context) = c.getSystemService(NotificationManager::class.java)

    fun kanaele(c: Context) = nm(c).createNotificationChannels(listOf(
        NotificationChannel(STILL, "Schutz läuft", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) },
        NotificationChannel(INFO, "Hinweise", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) },
    ))

    fun oeffnen(c: Context, ziel: String? = null): PendingIntent = PendingIntent.getActivity(
        c, ziel.hashCode(), Intent(c, MainActivity::class.java).putExtra("ziel", ziel), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun uhrzeit(t: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(t))

    fun laufend(c: Context, l: Lage): Notification {
        val pause = l.zustand == Zustand.PAUSE
        val aktion = PendingIntent.getForegroundService(c, if (pause) 1 else 2,
            Intent(c, SchutzDienst::class.java).setAction(if (pause) SchutzDienst.WEITER else SchutzDienst.PAUSE), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(c, STILL).setSmallIcon(R.drawable.zeichen).setOngoing(true).setShowWhen(false)
            .setContentTitle(if (pause) "Pause bis ${uhrzeit(l.pauseBis)}" else "Schutz ist an")
            .setContentText(when {
                pause -> null
                l.anmeldeseite -> "Dieses Netz wartet auf deine Anmeldung"
                l.rueckfall -> "DNS läuft gerade über das Netz, unverschlüsselt"
                else -> null
            })
            .setContentIntent(oeffnen(c))
            .addAction(Notification.Action.Builder(null as Icon?, if (pause) "Weiter schützen" else "5 Min. Pause", aktion).build())
            .build()
    }

    fun aktualisiere(c: Context, l: Lage) = nm(c).notify(ID_DIENST, laufend(c, l))

    private fun info(c: Context, id: Int, titel: String, text: String, ziel: String? = null) = nm(c).notify(id,
        Notification.Builder(c, INFO).setSmallIcon(R.drawable.zeichen).setContentTitle(titel).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(oeffnen(c, ziel)).setAutoCancel(true).build())

    fun ausgefallen(c: Context) = info(c, 2, "Schutz ist aus", "Der Filter hat angehalten. Dein Internet läuft normal weiter. Tippe, um ihn wieder einzuschalten.")
    fun wiederFrei(c: Context) = info(c, 3, "Das andere VPN ist aus", "Glas Schutz wieder einschalten?")
    fun mikrofon(c: Context, apps: List<String>) = info(c, 4, "Mikrofon im Hintergrund",
        apps.joinToString(", ") + if (apps.size == 1) " hat es benutzt, ohne sichtbar zu sein." else " haben es benutzt, ohne sichtbar zu sein.", "rechte")
    fun auffaellig(c: Context, apps: List<String>) = info(c, 5, if (apps.size == 1) "Eine App solltest du dir ansehen" else "${apps.size} Apps solltest du dir ansehen", apps.joinToString(", "), "sicherheit")
    fun weg(c: Context, id: Int) = nm(c).cancel(id)
}
