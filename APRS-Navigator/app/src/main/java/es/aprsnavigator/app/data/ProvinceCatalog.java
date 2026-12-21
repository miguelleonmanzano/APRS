package es.aprsnavigator.app.data;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import es.aprsnavigator.app.model.Province;

/** Catálogo de las 52 provincias españolas con sus rectángulos envolventes. */
public final class ProvinceCatalog {
    private static final List<Province> PROVINCES;

    static {
        List<Province> list = new ArrayList<>();
        // Rectángulos calculados a partir de los límites provinciales oficiales (WGS84).
        list.add(new Province("A Coruña", 42.45905, -9.30139, 43.79235, -7.66231));
        list.add(new Province("Álava", 42.47294, -3.28261, 43.21657, -2.23541));
        list.add(new Province("Albacete", 38.02600, -2.88289, 39.41824, -0.91579));
        list.add(new Province("Alicante", 37.84695, -1.09416, 38.88693, 0.23417));
        list.add(new Province("Almería", 35.93810, -3.14019, 37.91657, -1.63012));
        list.add(new Province("Asturias", 42.88254, -7.18249, 43.66648, -4.51084));
        list.add(new Province("Ávila", 40.08245, -5.73714, 41.16425, -4.16023));
        list.add(new Province("Badajoz", 37.94103, -7.33594, 39.45179, -4.64897));
        list.add(new Province("Barcelona", 41.19275, 1.35962, 42.31778, 2.77778));
        list.add(new Province("Bizkaia", 42.98192, -3.44906, 43.45721, -2.41260));
        list.add(new Province("Burgos", 41.45078, -4.33534, 43.19600, -2.51740));
        list.add(new Province("Cáceres", 39.03158, -7.54483, 40.48660, -4.95251));
        list.add(new Province("Cádiz", 36.00013, -6.47205, 37.05039, -5.08677));
        list.add(new Province("Cantabria", 42.75805, -4.85143, 43.51356, -3.15152));
        list.add(new Province("Castellón", 39.71470, -0.84630, 40.78863, 0.69108));
        list.add(new Province("Ceuta", 35.16816, -5.42026, 35.91652, -4.29543));
        list.add(new Province("Ciudad Real", 38.34276, -5.04695, 39.57676, -2.64099));
        list.add(new Province("Córdoba", 37.18433, -5.58564, 38.72619, -4.00082));
        list.add(new Province("Cuenca", 39.22666, -3.16550, 40.65769, -1.14240));
        list.add(new Province("Gipuzkoa", 42.89525, -2.60268, 43.39537, -1.72937));
        list.add(new Province("Girona", 41.65000, 1.72427, 42.49482, 3.33255));
        list.add(new Province("Granada", 36.69389, -4.32762, 38.08289, -2.20767));
        list.add(new Province("Guadalajara", 40.15271, -3.54110, 41.32556, -1.53564));
        list.add(new Province("Huelva", 36.79872, -7.52285, 38.20444, -6.12166));
        list.add(new Province("Huesca", 41.34781, -0.93417, 42.92237, 0.77131));
        list.add(new Province("Illes Balears", 38.64134, 1.15724, 40.09457, 4.32779));
        list.add(new Province("Jaén", 37.37835, -4.28674, 38.53297, -2.43660));
        list.add(new Province("La Rioja", 41.91914, -3.13427, 42.64214, -1.67966));
        list.add(new Province("Las Palmas", 27.73458, -15.83451, 29.41635, -13.33381));
        list.add(new Province("León", 42.03150, -7.07705, 43.23848, -4.73422));
        list.add(new Province("Lleida", 41.27604, 0.32004, 42.85832, 1.85506));
        list.add(new Province("Lugo", 42.32570, -7.99973, 43.76118, -6.81489));
        list.add(new Province("Madrid", 39.88472, -4.57499, 41.16058, -3.05619));
        list.add(new Province("Málaga", 36.31042, -5.60829, 37.27759, -3.76814));
        list.add(new Province("Melilla", 35.26546, -2.97032, 35.32029, -2.92329));
        list.add(new Province("Murcia", 37.37390, -2.34163, 38.75509, -0.64808));
        list.add(new Province("Navarra", 41.91358, -2.49931, 43.31024, -0.72395));
        list.add(new Province("Ourense", 41.80748, -8.36634, 42.57853, -6.73395));
        list.add(new Province("Palencia", 41.75917, -5.03189, 43.05705, -3.89147));
        list.add(new Province("Pontevedra", 41.86508, -8.94931, 42.85828, -7.86143));
        list.add(new Province("Salamanca", 40.23892, -6.93009, 41.28874, -5.08984));
        list.add(new Province("Santa Cruz de Tenerife", 27.63954, -18.16122, 28.85767, -16.11857));
        list.add(new Province("Segovia", 40.63343, -4.72134, 41.58608, -3.20735));
        list.add(new Province("Sevilla", 36.84219, -6.53609, 38.19578, -4.65335));
        list.add(new Province("Soria", 41.05651, -3.54144, 42.14550, -1.77537));
        list.add(new Province("Tarragona", 40.52305, 0.15918, 41.57749, 1.64474));
        list.add(new Province("Teruel", 39.84741, -1.80636, 41.35439, 0.29350));
        list.add(new Province("Toledo", 39.25842, -5.40611, 40.31426, -2.90823));
        list.add(new Province("Valladolid", 41.09401, -5.51673, 42.31184, -3.98441));
        list.add(new Province("Valencia", 38.68655, -1.52887, 40.20692, -0.02740));
        list.add(new Province("Zamora", 41.11717, -7.03359, 42.25216, -5.22887));
        list.add(new Province("Zaragoza", 40.93862, -2.17049, 42.74404, 0.38566));
        PROVINCES = Collections.unmodifiableList(list);
    }

    private ProvinceCatalog() {
    }

    public static List<Province> all() {
        return PROVINCES;
    }

    public static Province albacete() {
        for (Province p : PROVINCES) {
            if (p.name.equals("Albacete")) return p;
        }
        throw new IllegalStateException("Albacete no está en el catálogo");
    }

    public static Province findByName(String name) {
        if (name == null) return null;
        for (Province p : PROVINCES) {
            if (p.name.equalsIgnoreCase(name.trim())) return p;
        }
        return null;
    }

    public static List<Province> search(String query, int limit) {
        List<Province> out = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) return out;
        String q = normalize(query.trim());
        for (Province p : PROVINCES) {
            if (normalize(p.name).contains(q)) {
                out.add(p);
                if (out.size() >= limit) break;
            }
        }
        return out;
    }

    public static String normalize(String s) {
        String decomposed = Normalizer.normalize(s, Normalizer.Form.NFD);
        return decomposed.replaceAll("\\p{InCombiningDiacriticalMarks}+", "").toLowerCase(Locale.ROOT);
    }
}
