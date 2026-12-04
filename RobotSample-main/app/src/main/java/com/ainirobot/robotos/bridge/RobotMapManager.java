package com.ainirobot.robotos.bridge;

import android.graphics.Bitmap;
import android.os.Environment;
import android.text.TextUtils;
import android.util.Base64;
import android.util.Log;

import com.ainirobot.coreservice.client.Definition;
import com.ainirobot.coreservice.client.RobotApi;
import com.ainirobot.coreservice.client.listener.CommandListener;
import com.ainirobot.robotos.maputils.GlobalData;
import com.ainirobot.robotos.maputils.MapppUtils;
import com.ainirobot.robotos.maputils.RoverMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class RobotMapManager {
    private static final String TAG = "RobotMapManager";
    public static final String MAP_BASE_PATH = "/sdcard/robot/map";

    public interface OnMapPlacesChangedListener {
        void onPlacesChanged(String mapName);
    }

    private static final List<OnMapPlacesChangedListener> sPlacesListeners = new ArrayList<>();

    public static synchronized void addOnMapPlacesChangedListener(OnMapPlacesChangedListener listener) {
        if (listener != null && !sPlacesListeners.contains(listener)) {
            sPlacesListeners.add(listener);
        }
    }

    public static synchronized void removeOnMapPlacesChangedListener(OnMapPlacesChangedListener listener) {
        sPlacesListeners.remove(listener);
    }

    public static synchronized void notifyMapPlacesChanged(String mapName) {
        for (OnMapPlacesChangedListener l : new ArrayList<>(sPlacesListeners)) {
            try {
                l.onPlacesChanged(mapName);
            } catch (Throwable t) {
                Log.e(TAG, "Error in onPlacesChanged: " + t.getMessage());
            }
        }
    }

    public static String canonicalize(String s) {
        if (s == null) return "";
        String norm = s.toLowerCase()
                .replace("à", "a").replace("á", "a").replace("ả", "a").replace("ã", "a").replace("ạ", "a")
                .replace("â", "a").replace("ầ", "a").replace("ấ", "a").replace("ẩ", "a").replace("ẫ", "a").replace("ậ", "a")
                .replace("ă", "a").replace("ằ", "a").replace("ắ", "a").replace("ẳ", "a").replace("ẵ", "a").replace("ặ", "a")
                .replace("è", "e").replace("é", "e").replace("ẻ", "e").replace("ẽ", "e").replace("ẹ", "e")
                .replace("ê", "e").replace("ề", "e").replace("ế", "e").replace("ể", "e").replace("ễ", "e").replace("ệ", "e")
                .replace("ì", "i").replace("í", "i").replace("ỉ", "i").replace("ĩ", "i").replace("ị", "i")
                .replace("ò", "o").replace("ó", "o").replace("ỏ", "o").replace("õ", "o").replace("ọ", "o")
                .replace("ô", "o").replace("ồ", "o").replace("ố", "o").replace("ổ", "o").replace("ỗ", "o").replace("ộ", "o")
                .replace("ơ", "o").replace("ờ", "o").replace("ớ", "o").replace("ở", "o").replace("ỡ", "o").replace("ợ", "o")
                .replace("ù", "u").replace("ú", "u").replace("ủ", "u").replace("ũ", "u").replace("ụ", "u")
                .replace("ư", "u").replace("ừ", "u").replace("ứ", "u").replace("ử", "u").replace("ữ", "u").replace("ự", "u")
                .replace("ỳ", "y").replace("ý", "y").replace("ỷ", "y").replace("ỹ", "y").replace("ỵ", "y")
                .replace("đ", "d");
        return norm.replaceAll("[^a-z0-9]", "");
    }

    public static String normalizeMapName(String s) {
        if (s == null) return "";
        return s.replace("ă", "a").replace("ầ", "a").replace("ấ", "a").replace("ả", "a").replace("ã", "a").replace("ạ", "a")
                .replace("à", "a").replace("á", "a").replace("â", "a")
                .replace("Ă", "A").replace("Ầ", "A").replace("Ấ", "A")
                .replace("ê", "e").replace("ế", "e").replace("ề", "e").replace("ệ", "e")
                .replace("ô", "o").replace("ồ", "o").replace("ố", "o").replace("ơ", "o")
                .replace("ư", "u").replace("ừ", "u").replace("ứ", "u")
                .replace("đ", "d").replace("Đ", "D")
                .trim().toLowerCase();
    }

    public static File resolveMapDir(String mapName) {
        if (TextUtils.isEmpty(mapName)) return new File(MAP_BASE_PATH);
        File direct = new File(MAP_BASE_PATH, mapName);
        if (direct.exists() && direct.isDirectory()) return direct;

        try {
            File base = new File(MAP_BASE_PATH);
            File[] dirs = base.listFiles();
            if (dirs != null) {
                // 1. Try diacritic-insensitive and case-insensitive match
                String normTarget = normalizeMapName(mapName);
                String canonTarget = canonicalize(mapName);
                for (File d : dirs) {
                    if (d.isDirectory()) {
                        if (normalizeMapName(d.getName()).equalsIgnoreCase(normTarget)) {
                            return d;
                        }
                    }
                }
                // 2. Canonical exact match
                for (File d : dirs) {
                    if (d.isDirectory()) {
                        if (canonicalize(d.getName()).equals(canonTarget)) {
                            return d;
                        }
                    }
                }
                // 3. Try suffix / numeric ID match (e.g. "1110154527" or "0721090621")
                String[] parts = mapName.split("-");
                if (parts.length > 1) {
                    String suffix = parts[parts.length - 1].trim();
                    if (!TextUtils.isEmpty(suffix)) {
                        for (File d : dirs) {
                            if (d.isDirectory() && d.getName().endsWith(suffix)) {
                                return d;
                            }
                        }
                    }
                }
                // 4. Prefix match (e.g. "t2" matches "t2-1118154828", "tg" matches "tg-...")
                if (!TextUtils.isEmpty(canonTarget)) {
                    for (File d : dirs) {
                        if (d.isDirectory()) {
                            String cDir = canonicalize(d.getName());
                            if (cDir.startsWith(canonTarget) || canonTarget.startsWith(cDir)) {
                                return d;
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}

        return direct;
    }

    public static String getFloorLabelFromConfig(String mapName) {
        if (TextUtils.isEmpty(mapName)) return "";
        try {
            File configFile = new File(MAP_BASE_PATH, "floors_config.json");
            if (!configFile.exists()) {
                configFile = new File(Environment.getExternalStorageDirectory(), "robot/floors_config.json");
            }
            if (configFile.exists()) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(configFile), StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                reader.close();
                JSONArray arr = new JSONArray(sb.toString());
                String canon = canonicalize(mapName);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.getJSONObject(i);
                    String m = obj.optString("mapName", "");
                    if (m.equalsIgnoreCase(mapName) || canonicalize(m).equals(canon)) {
                        String label = obj.optString("floorLabel", "");
                        if (!TextUtils.isEmpty(label)) return label;
                        String num = obj.optString("floorNumber", "");
                        if (!TextUtils.isEmpty(num)) return num.toLowerCase().contains("tầng") ? num : ("Tầng " + num);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    public static class FloorItem {
        public String floorNumber;
        public String floorLabel;
        public String mapName;
        public String insideCabinPoint;
        public String outsideWaitingPoint;
        public Double elevatorX;
        public Double elevatorY;
        public Double elevatorTheta;

        public FloorItem(String floorNumber, String floorLabel, String mapName, String insideCabinPoint, String outsideWaitingPoint) {
            this(floorNumber, floorLabel, mapName, insideCabinPoint, outsideWaitingPoint, null, null, null);
        }

        public FloorItem(String floorNumber, String floorLabel, String mapName, String insideCabinPoint, String outsideWaitingPoint,
                         Double elevatorX, Double elevatorY, Double elevatorTheta) {
            this.floorNumber = floorNumber;
            this.floorLabel = floorLabel;
            this.mapName = mapName;
            this.insideCabinPoint = insideCabinPoint;
            this.outsideWaitingPoint = outsideWaitingPoint;
            this.elevatorX = elevatorX;
            this.elevatorY = elevatorY;
            this.elevatorTheta = elevatorTheta;
        }
    }

    public static List<FloorItem> getFloorConfigs() {
        List<FloorItem> list = new ArrayList<>();
        try {
            File configFile = new File(MAP_BASE_PATH, "floors_config.json");
            if (!configFile.exists()) {
                configFile = new File(Environment.getExternalStorageDirectory(), "robot/floors_config.json");
            }
            if (configFile.exists()) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(configFile), StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();

                JSONArray arr = new JSONArray(sb.toString());
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.getJSONObject(i);
                    String num = obj.optString("floorNumber", "");
                    String label = obj.optString("floorLabel", "");
                    String map = obj.optString("mapName", "");
                    String inside = obj.optString("insideCabinPoint", "TrongThangMay");
                    String outside = obj.optString("outsideWaitingPoint", "ChoThangMay");
                    Double ex = (obj.has("elevatorX") && !obj.isNull("elevatorX")) ? obj.getDouble("elevatorX") : null;
                    Double ey = (obj.has("elevatorY") && !obj.isNull("elevatorY")) ? obj.getDouble("elevatorY") : null;
                    Double eth = (obj.has("elevatorTheta") && !obj.isNull("elevatorTheta")) ? obj.getDouble("elevatorTheta") : null;
                    if (TextUtils.isEmpty(label)) {
                        label = !TextUtils.isEmpty(num) ? (num.toLowerCase().contains("tầng") ? num : ("Tầng " + num)) : ("Tầng " + (i + 1));
                    }
                    list.add(new FloorItem(num, label, map, inside, outside, ex, ey, eth));
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "getFloorConfigs error: " + t.getMessage());
        }
        if (list.isEmpty()) {
            List<String> maps = getAvailableMapList();
            for (String m : maps) {
                list.add(new FloorItem("", m, m, "TrongThangMay", "ChoThangMay"));
            }
        }
        return list;
    }

    public static boolean saveFloorConfigs(List<FloorItem> list) {
        if (list == null) return false;
        try {
            // Tìm điểm cabin dùng chung (Universal Cabin Point) nếu bất kỳ tầng nào đã có tọa độ
            Double sharedX = null, sharedY = null, sharedTheta = null;
            for (FloorItem item : list) {
                if (item.elevatorX != null && item.elevatorY != null) {
                    sharedX = item.elevatorX;
                    sharedY = item.elevatorY;
                    sharedTheta = item.elevatorTheta;
                    break;
                }
            }

            JSONArray arr = new JSONArray();
            for (FloorItem item : list) {
                JSONObject obj = new JSONObject();
                obj.put("floorNumber", !TextUtils.isEmpty(item.floorNumber) ? item.floorNumber : item.floorLabel);
                obj.put("floorLabel", !TextUtils.isEmpty(item.floorLabel) ? item.floorLabel : item.floorNumber);
                obj.put("mapName", item.mapName);
                obj.put("insideCabinPoint", !TextUtils.isEmpty(item.insideCabinPoint) ? item.insideCabinPoint : "TrongThangMay");
                obj.put("outsideWaitingPoint", !TextUtils.isEmpty(item.outsideWaitingPoint) ? item.outsideWaitingPoint : "ChoThangMay");
                obj.put("elevatorPoint", !TextUtils.isEmpty(item.insideCabinPoint) ? item.insideCabinPoint : "TrongThangMay");
                if (item.elevatorX != null && item.elevatorY != null) {
                    obj.put("elevatorX", item.elevatorX);
                    obj.put("elevatorY", item.elevatorY);
                    obj.put("elevatorTheta", item.elevatorTheta != null ? item.elevatorTheta : 0.0);
                } else if (sharedX != null && sharedY != null) {
                    // Áp dụng tọa độ cabin chung cho tất cả các tầng đã cấu hình
                    obj.put("elevatorX", sharedX);
                    obj.put("elevatorY", sharedY);
                    obj.put("elevatorTheta", sharedTheta != null ? sharedTheta : 0.0);
                } else {
                    obj.put("elevatorX", JSONObject.NULL);
                    obj.put("elevatorY", JSONObject.NULL);
                    obj.put("elevatorTheta", JSONObject.NULL);
                }
                arr.put(obj);
            }
            String json = arr.toString(2);

            File f1 = new File(MAP_BASE_PATH, "floors_config.json");
            if (f1.getParentFile() != null && !f1.getParentFile().exists()) f1.getParentFile().mkdirs();
            FileOutputStream fos1 = new FileOutputStream(f1);
            fos1.write(json.getBytes(StandardCharsets.UTF_8));
            fos1.close();

            File f2 = new File(Environment.getExternalStorageDirectory(), "robot/floors_config.json");
            if (f2.getParentFile() != null && !f2.getParentFile().exists()) f2.getParentFile().mkdirs();
            FileOutputStream fos2 = new FileOutputStream(f2);
            fos2.write(json.getBytes(StandardCharsets.UTF_8));
            fos2.close();

            Log.i(TAG, "saveFloorConfigs: Saved " + list.size() + " floors successfully!");
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "saveFloorConfigs error: " + t.getMessage(), t);
            return false;
        }
    }

    public static List<String> getAvailableMapList() {
        List<String> list = new ArrayList<>();
        try {
            File[] candidateDirs = new File[]{
                    new File(MAP_BASE_PATH),
                    new File(Environment.getExternalStorageDirectory(), "robot/map")
            };
            for (File dir : candidateDirs) {
                if (dir.exists() && dir.isDirectory()) {
                    File[] files = dir.listFiles();
                    if (files != null) {
                        for (File f : files) {
                            if (f.isDirectory() && !f.getName().startsWith(".")) {
                                String name = f.getName().trim();
                                String lower = name.toLowerCase();
                                // Loại bỏ hoàn toàn các thư mục rác / tạm thời / timeout
                                if (lower.contains("timeout") || lower.equals("temp") || lower.equals("tmp")
                                        || lower.equals("null") || lower.contains("cache") || lower.contains("log")
                                        || lower.contains("lost+found")) {
                                    continue;
                                }
                                File[] children = f.listFiles();
                                boolean hasMapData = (children != null && children.length > 0)
                                        || new File(dir, name + ".jpeg").exists();
                                if (hasMapData && !list.contains(name)) {
                                    list.add(name);
                                }
                            }
                        }
                    }
                }
            }
            if (GlobalData.getInstance() != null) {
                String cur = GlobalData.getInstance().getCurrentMapName();
                if (!TextUtils.isEmpty(cur) && !cur.toLowerCase().contains("timeout") && !list.contains(cur)) {
                    list.add(cur);
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "getAvailableMapList error: " + t.getMessage());
        }
        return list;
    }

    private static String sCurrentMapName = null;

    public static synchronized void setCurrentMapName(String name) {
        if (!TextUtils.isEmpty(name)) {
            sCurrentMapName = name.trim();
        }
    }

    public static void queryCurrentMapFromCoreService() {
        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().getCurrentMapName(0, new CommandListener() {
                    @Override
                    public void onResult(int status, String responseString) {
                        if (!TextUtils.isEmpty(responseString)) {
                            try {
                                if (responseString.trim().startsWith("{")) {
                                    JsonObject obj = new com.google.gson.JsonParser().parse(responseString).getAsJsonObject();
                                    if (obj.has("mapName")) {
                                        setCurrentMapName(obj.get("mapName").getAsString());
                                        return;
                                    }
                                }
                            } catch (Throwable ignored) {}
                            setCurrentMapName(responseString);
                        }
                    }
                    @Override
                    public void onError(int errorCode, String errorString) {}
                    @Override
                    public void onStatusUpdate(int status, String data) {}
                });
            }
        } catch (Throwable ignored) {}
    }

    public static String getCurrentMapName() {
        if (!TextUtils.isEmpty(sCurrentMapName)) {
            return sCurrentMapName;
        }
        try {
            if (GlobalData.getInstance() != null) {
                String m = GlobalData.getInstance().getCurrentMapName();
                if (!TextUtils.isEmpty(m)) return m;
            }
        } catch (Throwable ignored) {}
        List<String> list = getAvailableMapList();
        if (!list.isEmpty()) return list.get(0);
        return "tăng 2-1110154527";
    }

    public static JsonObject buildMapDataJson(String currentMap) {
        JsonObject root = new JsonObject();
        root.addProperty("type", "MAP_DATA");

        if (TextUtils.isEmpty(currentMap)) {
            try {
                if (GlobalData.getInstance() != null) {
                    currentMap = GlobalData.getInstance().getCurrentMapName();
                }
            } catch (Throwable ignored) {}
        }
        if (TextUtils.isEmpty(currentMap)) {
            currentMap = "tăng 2-1110154527";
        }
        File mapDir = resolveMapDir(currentMap);
        String actualMap = (mapDir != null && mapDir.exists()) ? mapDir.getName() : currentMap;
        root.addProperty("currentMap", actualMap);

        // Map list
        JsonArray mapArray = new JsonArray();
        List<String> allMaps = getAvailableMapList();
        for (String m : allMaps) {
            mapArray.add(m);
        }
        root.add("mapList", mapArray);

        // 1. Try to load High-Resolution continuous map: check pgm.zip, navi_data/map.pgm, and map.pgm
        String imageBase64 = "";
        try {
            RoverMap roverMap = null;
            File zipFile = new File(mapDir, "pgm.zip");
            if (zipFile.exists()) {
                Log.i(TAG, "Loading map from pgm.zip: " + zipFile.getAbsolutePath());
                roverMap = MapppUtils.loadMap(zipFile.getAbsolutePath());
            }

            if (roverMap == null || roverMap.bitmap == null) {
                File pgmFile = new File(mapDir, "navi_data/map.pgm");
                if (!pgmFile.exists()) {
                    pgmFile = new File(mapDir, "map.pgm");
                }
                if (pgmFile.exists()) {
                    Log.i(TAG, "Loading map from pgm file: " + pgmFile.getAbsolutePath());
                    roverMap = MapppUtils.loadMapNew(pgmFile.getAbsolutePath());
                }
            }

            if (roverMap != null && roverMap.bitmap != null) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                roverMap.bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos);
                imageBase64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                root.addProperty("originX", roverMap.x);
                root.addProperty("originY", roverMap.y);
                root.addProperty("resolution", roverMap.res);
                root.addProperty("pgmWidth", roverMap.width);
                root.addProperty("pgmHeight", roverMap.height);
                Log.i(TAG, "Loaded full-res continuous map: " + roverMap.width + "x" + roverMap.height + ", res=" + roverMap.res);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed loading full-res map: " + t.getMessage());
        }

        // 2. Fallback to thumbnail jpeg if full map was not available
        if (TextUtils.isEmpty(imageBase64)) {
            try {
                File imgFile = new File(MAP_BASE_PATH, actualMap + ".jpeg");
                if (!imgFile.exists()) {
                    imgFile = new File(mapDir, "map.jpeg");
                }
                if (imgFile.exists()) {
                    byte[] bytes = new byte[(int) imgFile.length()];
                    FileInputStream fis = new FileInputStream(imgFile);
                    fis.read(bytes);
                    fis.close();
                    imageBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP);
                }
            } catch (Throwable t) {
                Log.e(TAG, "Failed to read map jpeg: " + t.getMessage());
            }
        }
        root.addProperty("imageBase64", imageBase64);

        root.add("places", readMapPlaces(mapDir, currentMap, actualMap, true));
        return root;
    }

    public static JsonArray getStoredMapPlaces(String mapName) {
        if (TextUtils.isEmpty(mapName)) return new JsonArray();
        File dir = resolveMapDir(mapName);
        if (dir == null || !dir.isDirectory() || !dir.getName().equalsIgnoreCase(mapName)) return new JsonArray();
        return readMapPlaces(dir, mapName, dir.getName(), false);
    }

    private static JsonArray readMapPlaces(File mapDir, String currentMap, String actualMap, boolean includeLivePlaces) {
        Map<String, JsonObject> placesMap = new LinkedHashMap<>();
        try {
            File placeFile = new File(mapDir, "place.json");
            if (placeFile.exists()) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(placeFile), StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                reader.close();

                JSONArray arr = new JSONArray(sb.toString());
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.getJSONObject(i);
                    double x = item.optDouble("x", 0.0);
                    double y = item.optDouble("y", 0.0);
                    double theta = item.optDouble("theta", 0.0);
                    String name = "";
                    if (item.has("name")) {
                        JSONObject nameObj = item.optJSONObject("name");
                        if (nameObj != null) {
                            if (nameObj.has("vi_VN")) {
                                name = nameObj.getString("vi_VN");
                            } else if (nameObj.has("en_US")) {
                                name = nameObj.getString("en_US");
                            } else if (nameObj.has("zh_CN")) {
                                name = nameObj.getString("zh_CN");
                            } else if (nameObj.keys().hasNext()) {
                                name = nameObj.getString(nameObj.keys().next());
                            }
                        } else {
                            name = item.optString("name", "");
                        }
                    }
                    if (TextUtils.isEmpty(name)) {
                        name = "Point " + (i + 1);
                    }

                    JsonObject p = new JsonObject();
                    p.addProperty("name", name);
                    p.addProperty("x", Math.round(x * 100.0) / 100.0);
                    p.addProperty("y", Math.round(y * 100.0) / 100.0);
                    p.addProperty("theta", Math.round(theta * 100.0) / 100.0);
                    placesMap.put(name.toLowerCase(), p);
                }
                Log.i(TAG, "Loaded " + placesMap.size() + " places from place.json for map: " + currentMap);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Failed to read place.json: " + t.getMessage());
        }

        // Merge places from CoreService ONLY if actualMap is truly the robot's currently active map in RAM
        String activeMap = includeLivePlaces ? getCurrentMapName() : null;
        boolean isActiveMap = false;
        if (!TextUtils.isEmpty(activeMap) && !TextUtils.isEmpty(actualMap)) {
            String cActive = canonicalize(activeMap);
            String cActual = canonicalize(actualMap);
            isActiveMap = cActive.equals(cActual) ||
                    normalizeMapName(activeMap).equalsIgnoreCase(normalizeMapName(actualMap));
        }
        if (isActiveMap) {
            try {
                if (RobotApi.getInstance().isApiConnectedService()) {
                    List<com.ainirobot.coreservice.client.actionbean.Pose> placeList = RobotApi.getInstance().getPlaceList();
                    if (placeList != null && !placeList.isEmpty()) {
                        for (com.ainirobot.coreservice.client.actionbean.Pose p : placeList) {
                            if (p == null || TextUtils.isEmpty(p.getName())) continue;
                            String key = p.getName().toLowerCase();
                            if (!placesMap.containsKey(key)) {
                                JsonObject item = new JsonObject();
                                item.addProperty("name", p.getName());
                                item.addProperty("x", Math.round(p.getX() * 100.0) / 100.0);
                                item.addProperty("y", Math.round(p.getY() * 100.0) / 100.0);
                                item.addProperty("theta", Math.round(p.getTheta() * 100.0) / 100.0);
                                placesMap.put(key, item);
                            }
                        }
                        Log.i(TAG, "Loaded " + placesMap.size() + " places from CoreService getPlaceList() fallback for active map: " + actualMap);
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "getPlaceList from CoreService failed: " + t.getMessage());
            }
        }

        JsonArray placesArray = new JsonArray();
        for (JsonObject p : placesMap.values()) {
            placesArray.add(p);
        }
        return placesArray;
    }

    public static void switchMap(final String mapName, final CommandListener listener) {
        try {
            File mapDir = resolveMapDir(mapName);
            final String actualMap = (mapDir != null && mapDir.exists()) ? mapDir.getName() : mapName;
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().switchMap(0, actualMap, new CommandListener() {
                    @Override
                    public void onResult(int result, String message) {
                        boolean ok = (result == Definition.RESULT_OK || "succeed".equalsIgnoreCase(message));
                        if (ok) {
                            try {
                                if (GlobalData.getInstance() != null) {
                                    GlobalData.getInstance().setCurrentMapName(actualMap);
                                }
                            } catch (Throwable ignored) {}
                            notifyMapPlacesChanged(actualMap);
                        }
                        if (listener != null) {
                            listener.onResult(result, message);
                        }
                    }
                });
            } else if (listener != null) {
                listener.onResult(Definition.ACTION_RESPONSE_ALREADY_RUN, "CoreService not connected");
            }
        } catch (Throwable t) {
            Log.e(TAG, "switchMap error: " + t.getMessage());
            if (listener != null) {
                listener.onResult(-1, t.getMessage());
            }
        }
    }

    public static boolean saveOrUpdatePlaceToDisk(String currentMap, String placeName, float x, float y, float theta) {
        if (TextUtils.isEmpty(currentMap) || TextUtils.isEmpty(placeName)) return false;
        try {
            File mapDir = resolveMapDir(currentMap);
            if (!mapDir.exists()) {
                mapDir.mkdirs();
            }
            File placeFile = new File(mapDir, "place.json");
            JSONArray arr = new JSONArray();
            if (placeFile.exists()) {
                try {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(placeFile), StandardCharsets.UTF_8));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        sb.append(line);
                    }
                    reader.close();
                    if (sb.length() > 0) {
                        arr = new JSONArray(sb.toString());
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "Failed reading existing place.json: " + t.getMessage());
                }
            }

            boolean updated = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.getJSONObject(i);
                String existingName = "";
                if (item.has("name")) {
                    JSONObject nameObj = item.optJSONObject("name");
                    if (nameObj != null) {
                        if (nameObj.has("vi_VN")) existingName = nameObj.getString("vi_VN");
                        else if (nameObj.has("en_US")) existingName = nameObj.getString("en_US");
                        else if (nameObj.has("zh_CN")) existingName = nameObj.getString("zh_CN");
                    } else {
                        existingName = item.optString("name", "");
                    }
                }
                if (placeName.equalsIgnoreCase(existingName)) {
                    item.put("x", x);
                    item.put("y", y);
                    item.put("theta", theta);
                    updated = true;
                    break;
                }
            }

            if (!updated) {
                JSONObject newItem = new JSONObject();
                newItem.put("x", x);
                newItem.put("y", y);
                newItem.put("theta", theta);
                JSONObject nameObj = new JSONObject();
                nameObj.put("vi_VN", placeName);
                nameObj.put("en_US", placeName);
                nameObj.put("zh_CN", placeName);
                newItem.put("name", nameObj);
                arr.put(newItem);
            }

            OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(placeFile), StandardCharsets.UTF_8);
            writer.write(arr.toString(2));
            writer.flush();
            writer.close();
            Log.i(TAG, "Successfully persisted place '" + placeName + "' to " + placeFile.getAbsolutePath());
            notifyMapPlacesChanged(currentMap);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "saveOrUpdatePlaceToDisk error: " + t.getMessage(), t);
            return false;
        }
    }

    public static boolean deletePlaceFromDisk(String currentMap, String placeName) {
        if (TextUtils.isEmpty(currentMap) || TextUtils.isEmpty(placeName)) return false;
        try {
            File mapDir = resolveMapDir(currentMap);
            File placeFile = new File(mapDir, "place.json");
            if (!placeFile.exists()) return true;

            BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(placeFile), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            reader.close();

            JSONArray arr = new JSONArray(sb.toString());
            JSONArray newArr = new JSONArray();
            boolean found = false;

            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.getJSONObject(i);
                String existingName = "";
                if (item.has("name")) {
                    JSONObject nameObj = item.optJSONObject("name");
                    if (nameObj != null) {
                        if (nameObj.has("vi_VN")) existingName = nameObj.getString("vi_VN");
                        else if (nameObj.has("en_US")) existingName = nameObj.getString("en_US");
                        else if (nameObj.has("zh_CN")) existingName = nameObj.getString("zh_CN");
                    } else {
                        existingName = item.optString("name", "");
                    }
                }
                if (placeName.trim().equalsIgnoreCase(existingName.trim()) ||
                    normalizeMapName(placeName).equalsIgnoreCase(normalizeMapName(existingName))) {
                    found = true;
                    continue; // Skip this one to delete
                }
                newArr.put(item);
            }

            if (found) {
                OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(placeFile), StandardCharsets.UTF_8);
                writer.write(newArr.toString(2));
                writer.flush();
                writer.close();
                Log.i(TAG, "Successfully deleted place '" + placeName + "' from " + placeFile.getAbsolutePath());
                notifyMapPlacesChanged(currentMap);
            }
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "deletePlaceFromDisk error: " + t.getMessage(), t);
            return false;
        }
    }

    public static JsonObject getPlaceByName(String mapName, String placeName) {
        if (TextUtils.isEmpty(placeName)) return null;
        try {
            JsonObject mapData = buildMapDataJson(mapName);
            com.google.gson.JsonArray places = (mapData != null && mapData.has("places"))
                    ? mapData.getAsJsonArray("places")
                    : new com.google.gson.JsonArray();

            // Also merge live places directly from CoreService ONLY if mapName is active
            String activeMap = getCurrentMapName();
            boolean isActiveMap = !TextUtils.isEmpty(activeMap) && (
                    canonicalize(activeMap).equals(canonicalize(mapName)) ||
                    normalizeMapName(activeMap).equalsIgnoreCase(normalizeMapName(mapName))
            );
            if (isActiveMap && RobotApi.getInstance().isApiConnectedService()) {
                try {
                    List<com.ainirobot.coreservice.client.actionbean.Pose> liveList = RobotApi.getInstance().getPlaceList();
                    if (liveList != null && !liveList.isEmpty()) {
                        for (com.ainirobot.coreservice.client.actionbean.Pose lp : liveList) {
                            if (lp == null || TextUtils.isEmpty(lp.getName())) continue;
                            boolean exists = false;
                            for (com.google.gson.JsonElement el : places) {
                                if (lp.getName().equalsIgnoreCase(el.getAsJsonObject().get("name").getAsString())) {
                                    exists = true;
                                    break;
                                }
                            }
                            if (!exists) {
                                JsonObject obj = new JsonObject();
                                obj.addProperty("name", lp.getName());
                                obj.addProperty("x", Math.round(lp.getX() * 100.0) / 100.0);
                                obj.addProperty("y", Math.round(lp.getY() * 100.0) / 100.0);
                                obj.addProperty("theta", Math.round(lp.getTheta() * 100.0) / 100.0);
                                places.add(obj);
                            }
                        }
                    }
                } catch (Throwable ignored) {}
            }

            final String targetTrim = placeName.trim();
            final String cTarget = canonicalize(targetTrim);

            // Level 1: Exact case-insensitive match
            for (com.google.gson.JsonElement el : places) {
                JsonObject p = el.getAsJsonObject();
                if (p.has("name") && targetTrim.equalsIgnoreCase(p.get("name").getAsString().trim())) {
                    return p;
                }
            }

            // Level 2: Canonical exact match (strips diacritics, spaces, underscores)
            for (com.google.gson.JsonElement el : places) {
                JsonObject p = el.getAsJsonObject();
                if (p.has("name")) {
                    String cName = canonicalize(p.get("name").getAsString());
                    if (cTarget.equals(cName)) {
                        return p;
                    }
                }
            }

            // Level 3: Canonical substring match
            for (com.google.gson.JsonElement el : places) {
                JsonObject p = el.getAsJsonObject();
                if (p.has("name")) {
                    String cName = canonicalize(p.get("name").getAsString());
                    if (!TextUtils.isEmpty(cTarget) && !TextUtils.isEmpty(cName) &&
                            (cName.contains(cTarget) || cTarget.contains(cName))) {
                        return p;
                    }
                }
            }

            // Level 4: Semantic elevator matching
            boolean isElevatorSearch = cTarget.contains("thang") || cTarget.contains("cabin") || cTarget.contains("cho") || cTarget.contains("trong");
            if (isElevatorSearch) {
                boolean isCabin = cTarget.contains("trong") || cTarget.contains("cabin");
                for (com.google.gson.JsonElement el : places) {
                    JsonObject p = el.getAsJsonObject();
                    if (p.has("name")) {
                        String cName = canonicalize(p.get("name").getAsString());
                        if (isCabin) {
                            if (cName.contains("trongthang") || cName.contains("cabin") || cName.contains("buongthang")
                                    || (cName.contains("trong") && cName.contains("thang")) || cName.contains("trongtm")
                                    || cName.contains("diemtrong")) {
                                return p;
                            }
                        } else {
                            if (cName.contains("chothang") || cName.contains("sanhthang")
                                    || (cName.contains("cho") && cName.contains("thang")) || cName.contains("chotm")
                                    || cName.contains("sanhcho") || cName.contains("diemcho")) {
                                return p;
                            }
                        }
                    }
                }
                // Universal cabin point fallback if not found on this map
                if (isCabin) {
                    JsonObject universalCabin = getUniversalCabinPoint();
                    if (universalCabin != null) {
                        Log.i(TAG, "getPlaceByName: Using universal cabin point for map '" + mapName + "': " + universalCabin);
                        return universalCabin;
                    }
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "getPlaceByName error: " + t.getMessage());
        }
        return null;
    }

    public static JsonObject getUniversalCabinPoint() {
        try {
            // 1. Check floors_config.json
            File configFile = new File(MAP_BASE_PATH, "floors_config.json");
            if (configFile.exists()) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(configFile), StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();

                JSONArray arr = new JSONArray(sb.toString());
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject fc = arr.getJSONObject(i);
                    if (fc.has("elevatorX") && !fc.isNull("elevatorX") &&
                        fc.has("elevatorY") && !fc.isNull("elevatorY")) {
                        JsonObject obj = new JsonObject();
                        String pName = fc.optString("insideCabinPoint", "TrongThangMay");
                        if (TextUtils.isEmpty(pName)) pName = "TrongThangMay";
                        obj.addProperty("name", pName);
                        obj.addProperty("x", Math.round(fc.getDouble("elevatorX") * 100.0) / 100.0);
                        obj.addProperty("y", Math.round(fc.getDouble("elevatorY") * 100.0) / 100.0);
                        obj.addProperty("theta", Math.round(fc.optDouble("elevatorTheta", 0.0) * 100.0) / 100.0);
                        Log.i(TAG, "getUniversalCabinPoint loaded from floors_config.json: " + obj);
                        return obj;
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "getUniversalCabinPoint error: " + t.getMessage());
        }

        // 2. Fallback: inspect any map directory's place.json for an inside cabin point
        try {
            File baseDir = new File(MAP_BASE_PATH);
            File[] dirs = baseDir.listFiles();
            if (dirs != null) {
                for (File dir : dirs) {
                    if (!dir.isDirectory()) continue;
                    File pf = new File(dir, "place.json");
                    if (!pf.exists()) continue;
                    JsonObject md = buildMapDataJson(dir.getName());
                    if (md != null && md.has("places")) {
                        for (com.google.gson.JsonElement el : md.getAsJsonArray("places")) {
                            JsonObject p = el.getAsJsonObject();
                            if (p.has("name")) {
                                String cName = canonicalize(p.get("name").getAsString());
                                if (cName.contains("trongthang") || cName.contains("cabin") || cName.contains("buongthang")
                                        || (cName.contains("trong") && cName.contains("thang"))) {
                                    Log.i(TAG, "getUniversalCabinPoint fallback from map '" + dir.getName() + "': " + p);
                                    return p;
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "getUniversalCabinPoint fallback error: " + t.getMessage());
        }
        return null;
    }
}

