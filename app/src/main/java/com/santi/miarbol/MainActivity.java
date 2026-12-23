package com.santi.miarbol;

import android.app.Activity;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.util.Base64;
import org.json.JSONArray;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.Map;
import android.os.Bundle;
import android.os.Process;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final long HORA = 3600000L;
    private WebView web;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.addJavascriptInterface(new Puente(), "Android");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onPause() {
        super.onPause();
        web.evaluateJavascript("window.pausar&&pausar()", null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.evaluateJavascript("window.volver&&volver()", null);
    }

    private static Calendar dia(long t, int hora) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        c.set(Calendar.HOUR_OF_DAY, hora);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c;
    }

    // Prender la pantalla menos de esto no corta la hora
    private static final long DESCUIDO = 2 * 60000L;

    static long[] contar(List<long[]> eventos, long marca, long ahora) {
        long[] r = {0, marca};
        long apagada = -1, prendida = -1;
        for (long[] x : eventos) {
            if (x[1] == 1) {
                if (prendida < 0) prendida = x[0];
            } else {
                boolean descuido = apagada >= 0 && prendida >= 0 && x[0] - prendida < DESCUIDO;
                if (!descuido && (prendida >= 0 || apagada < 0)) {
                    if (apagada >= 0) tramo(apagada, prendida, marca, r);
                    apagada = x[0];
                }
                prendida = -1;
            }
        }
        if (apagada >= 0) tramo(apagada, prendida >= 0 ? prendida : ahora, marca, r);
        return r;
    }

    /** Suma las horas completas de un descanso, solo de 8 a 23. */
    private static void tramo(long desde, long hasta, long marca, long[] r) {
        Calendar d = dia(desde, 8);
        while (d.getTimeInMillis() < hasta) {
            long ini = d.getTimeInMillis();
            long fin = Math.min(hasta, dia(ini, 23).getTimeInMillis());
            for (long t = Math.max(desde, ini) + HORA; t <= fin; t += HORA) {
                if (t > marca) {
                    r[0]++;
                    r[1] = Math.max(r[1], t);
                }
            }
            d.add(Calendar.DATE, 1);
        }
    }

    /** Tiempo de cada app en primer plano entre dos momentos, sin contar la pantalla de inicio. */
    private Map<String, Long> tiempos(long desde, long hasta) {
                UsageStatsManager m = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
                // Se mira desde un rato antes para no perder la app abierta a medianoche
                UsageEvents ev = m.queryEvents(desde - 3 * HORA, hasta);
                UsageEvents.Event e = new UsageEvents.Event();
                Map<String, Long> total = new HashMap<>();
                String actual = null;
                long inicio = 0;
                boolean bloqueado = false;
                while (ev.hasNextEvent()) {
                    ev.getNextEvent(e);
                    int tipo = e.getEventType();
                    boolean abre = tipo == UsageEvents.Event.ACTIVITY_RESUMED;
                    boolean cierra = tipo == UsageEvents.Event.SCREEN_NON_INTERACTIVE
                            || ((tipo == UsageEvents.Event.ACTIVITY_PAUSED || tipo == UsageEvents.Event.ACTIVITY_STOPPED)
                            && e.getPackageName().equals(actual));
                    if (tipo == UsageEvents.Event.KEYGUARD_SHOWN && !bloqueado) {
                        if (actual != null) sumar(total, actual, e.getTimeStamp() - Math.max(inicio, desde));
                        bloqueado = true;
                    } else if (tipo == UsageEvents.Event.KEYGUARD_HIDDEN) {
                        if (bloqueado) inicio = e.getTimeStamp();
                        bloqueado = false;
                    }
                    if ((abre || cierra) && actual != null) {
                        if (!bloqueado) sumar(total, actual, e.getTimeStamp() - Math.max(inicio, desde));
                        actual = null;
                    }
                    if (abre) {
                        actual = e.getPackageName();
                        inicio = e.getTimeStamp();
                    }
                }
                if (actual != null && !bloqueado) sumar(total, actual, hasta - Math.max(inicio, desde));

                PackageManager pm = getPackageManager();
                ResolveInfo casa = pm.resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
                if (casa != null) total.remove(casa.activityInfo.packageName);
        return total;
    }

    private static void sumar(Map<String, Long> total, String app, long ms) {
        if (ms > 0) total.put(app, total.getOrDefault(app, 0L) + ms);
    }

    /** "En uso" es pantalla encendida y celu desbloqueado. Devuelve {momento, 1 empieza o 0 termina}. */
    static List<long[]> enUso(List<long[]> eventos) {
        boolean encendida = false, bloqueado = false;
        int antes = -1;
        List<long[]> lista = new ArrayList<>();
        for (long[] x : eventos) {
            if (x[1] == UsageEvents.Event.SCREEN_INTERACTIVE) encendida = true;
            else if (x[1] == UsageEvents.Event.SCREEN_NON_INTERACTIVE) encendida = false;
            else if (x[1] == UsageEvents.Event.KEYGUARD_SHOWN) bloqueado = true;
            else if (x[1] == UsageEvents.Event.KEYGUARD_HIDDEN) { bloqueado = false; encendida = true; }
            else continue;
            int uso = encendida && !bloqueado ? 1 : 0;
            if (uso != antes) lista.add(new long[]{x[0], uso});
            antes = uso;
        }
        return lista;
    }

    private List<long[]> pantalla(long desde) {
        UsageStatsManager m = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        UsageEvents ev = m.queryEvents(desde, System.currentTimeMillis());
        UsageEvents.Event e = new UsageEvents.Event();
        List<long[]> lista = new ArrayList<>();
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e);
            lista.add(new long[]{e.getTimeStamp(), e.getEventType()});
        }
        return enUso(lista);
    }

    private static String icono(Drawable d) {
        Bitmap b = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, 72, 72);
        d.draw(new Canvas(b));
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, o);
        return "data:image/png;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
    }

    private class Puente {
        /** Apps usadas en un día (yyyy-MM-dd), de más a menos minutos. */
        @JavascriptInterface
        public String usoApps(String fecha) {
            try {
                Calendar ini = dia(new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(fecha).getTime(), 0);
                long desde = ini.getTimeInMillis();
                ini.add(Calendar.DATE, 1);
                long hasta = Math.min(ini.getTimeInMillis(), System.currentTimeMillis());
                PackageManager pm = getPackageManager();
                Map<String, Long> total = tiempos(desde, hasta);
                List<Map.Entry<String, Long>> orden = new ArrayList<>(total.entrySet());
                orden.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
                JSONArray lista = new JSONArray();
                for (Map.Entry<String, Long> x : orden) {
                    if (x.getValue() < 60000 || lista.length() >= 12) break;
                    JSONObject o = new JSONObject();
                    o.put("minutos", x.getValue() / 60000);
                    try {
                        o.put("nombre", pm.getApplicationLabel(pm.getApplicationInfo(x.getKey(), 0)).toString());
                        o.put("icono", icono(pm.getApplicationIcon(x.getKey())));
                    } catch (PackageManager.NameNotFoundException ex) {
                        o.put("nombre", x.getKey());
                    }
                    lista.put(o);
                }
                return lista.toString();
            } catch (Exception ex) {
                return "[]";
            }
        }

        @JavascriptInterface
        public boolean tienePermiso() {
            AppOpsManager a = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
            return a.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), getPackageName())
                    == AppOpsManager.MODE_ALLOWED;
        }

        @JavascriptInterface
        public void pedirPermiso() {
            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        }

        /** Minutos usando apps por día, en los últimos 7 días. */
        @JavascriptInterface
        public String usoPorDia() {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            JSONObject total = new JSONObject();
            Calendar d = dia(System.currentTimeMillis(), 0);
            d.add(Calendar.DATE, -6);
            try {
                while (d.getTimeInMillis() < System.currentTimeMillis()) {
                    long desde = d.getTimeInMillis();
                    d.add(Calendar.DATE, 1);
                    long ms = 0;
                    for (long t : tiempos(desde, Math.min(d.getTimeInMillis(), System.currentTimeMillis())).values()) ms += t;
                    if (ms > 0) total.put(f.format(desde), ms / 60000.0);
                }
            } catch (Exception ex) {
                return "{}";
            }
            return total.toString();
        }

        /** Frutas ganadas después de "marca", como "cantidad,nuevaMarca". */
        @JavascriptInterface
        public String frutasDesde(double marca) {
            long ahora = System.currentTimeMillis();
            long desde = Math.max((long) marca, ahora - 7 * 24 * HORA) - 24 * HORA;
            long[] r = contar(pantalla(desde), (long) marca, ahora);
            return Math.min(r[0], 15) + "," + r[1];
        }
    }
}
