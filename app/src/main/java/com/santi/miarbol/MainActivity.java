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

    /** Cambios de pantalla: {momento, 1 si se encendió o 0 si se apagó}. */
    private List<long[]> pantalla(long desde) {
        UsageStatsManager m = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        UsageEvents ev = m.queryEvents(desde, System.currentTimeMillis());
        UsageEvents.Event e = new UsageEvents.Event();
        List<long[]> lista = new ArrayList<>();
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e);
            if (e.getEventType() == UsageEvents.Event.SCREEN_INTERACTIVE) lista.add(new long[]{e.getTimeStamp(), 1});
            if (e.getEventType() == UsageEvents.Event.SCREEN_NON_INTERACTIVE) lista.add(new long[]{e.getTimeStamp(), 0});
        }
        return lista;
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
                UsageStatsManager m = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
                // Se mira desde un rato antes para no perder la app abierta a medianoche
                UsageEvents ev = m.queryEvents(desde - 3 * HORA, hasta);
                UsageEvents.Event e = new UsageEvents.Event();
                Map<String, Long> total = new HashMap<>();
                String actual = null;
                long inicio = 0;
                while (ev.hasNextEvent()) {
                    ev.getNextEvent(e);
                    int tipo = e.getEventType();
                    boolean abre = tipo == UsageEvents.Event.ACTIVITY_RESUMED;
                    boolean cierra = tipo == UsageEvents.Event.SCREEN_NON_INTERACTIVE
                            || ((tipo == UsageEvents.Event.ACTIVITY_PAUSED || tipo == UsageEvents.Event.ACTIVITY_STOPPED)
                            && e.getPackageName().equals(actual));
                    if ((abre || cierra) && actual != null) {
                        sumar(total, actual, e.getTimeStamp() - Math.max(inicio, desde));
                        actual = null;
                    }
                    if (abre) {
                        actual = e.getPackageName();
                        inicio = e.getTimeStamp();
                    }
                }
                if (actual != null) sumar(total, actual, hasta - Math.max(inicio, desde));

                PackageManager pm = getPackageManager();
                ResolveInfo casa = pm.resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
                if (casa != null) total.remove(casa.activityInfo.packageName);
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

        private void sumar(Map<String, Long> total, String app, long ms) {
            if (ms > 0) total.put(app, total.getOrDefault(app, 0L) + ms);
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

        /** Minutos de pantalla encendida por día, en los últimos 7 días. */
        @JavascriptInterface
        public String usoPorDia() {
            Calendar ini = dia(System.currentTimeMillis(), 0);
            ini.add(Calendar.DATE, -6);
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            JSONObject total = new JSONObject();
            long encendida = -1;
            List<long[]> lista = pantalla(ini.getTimeInMillis());
            lista.add(new long[]{System.currentTimeMillis(), 0});
            try {
                for (long[] x : lista) {
                    if (x[1] == 1) {
                        if (encendida < 0) encendida = x[0];
                    } else if (encendida >= 0) {
                        while (encendida < x[0]) {
                            Calendar fin = dia(encendida, 0);
                            fin.add(Calendar.DATE, 1);
                            long corte = Math.min(x[0], fin.getTimeInMillis());
                            String k = f.format(encendida);
                            total.put(k, total.optDouble(k, 0) + (corte - encendida) / 60000.0);
                            encendida = corte;
                        }
                        encendida = -1;
                    }
                }
            } catch (Exception ex) {
                return "{}";
            }
            return total.toString();
        }

        /** Horas seguidas con la pantalla apagada, de 8 a 23, en descansos terminados después de "desde". */
        @JavascriptInterface
        public int frutasDesde(double desde) {
            long marca = (long) desde;
            long apagada = -1;
            int frutas = 0;
            for (long[] x : pantalla(marca - 24 * HORA)) {
                if (x[1] == 0) {
                    apagada = x[0];
                } else if (apagada >= 0) {
                    if (x[0] > marca) {
                        Calendar d = dia(apagada, 8);
                        while (d.getTimeInMillis() < x[0]) {
                            long ini = d.getTimeInMillis();
                            long fin = dia(ini, 23).getTimeInMillis();
                            frutas += (int) (Math.max(0, Math.min(x[0], fin) - Math.max(apagada, ini)) / HORA);
                            d.add(Calendar.DATE, 1);
                        }
                    }
                    apagada = -1;
                }
            }
            return Math.min(frutas, 15);
        }
    }
}
