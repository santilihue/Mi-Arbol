package com.santi.miarbol;

import android.app.Activity;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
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

    private class Puente {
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
