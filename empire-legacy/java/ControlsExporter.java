package com.rommyapps.empiredroid;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/**
 * Converts the launcher's touch layout (positions in % of screen, sizes in % of height) to the
 * engine's on-screen controls profile. Icons 40+ are the launcher's own (assets/inputcontrols/icons).
 */
public class ControlsExporter {
    private static final Map<String, String> KEYS = new HashMap<>();
    private static final Map<String, Integer> ICONS = new HashMap<>();
    /** Size in % of screen height that the engine draws at scale 1.0. */
    private static final float BASE_SIZE = 13f;
    /** Buttons are drawn at 80% of the layout size; keep in step with BTN_K on the launcher page. */
    private static final float BUTTON_K = 1.0f;
    /** Stick scale: about 30% of screen height, as on the launcher page. */
    private static final float STICK_SCALE = 1.15f;

    static {
        String[][] k = {
                {"fire", "MOUSE_LEFT_BUTTON"}, {"aim", "MOUSE_RIGHT_BUTTON"}, {"cover", "KEY_Q"}, {"jump", "KEY_SPACE"},
                {"act", "KEY_E"}, {"melee", "KEY_F"}, {"reload", "KEY_R"}, {"wheel", "MOUSE_SCROLL_UP"},
                {"run", "KEY_SHIFT_L"}, {"map", "KEY_TAB"}, {"pause", "KEY_ESC"},
                {"gas", "KEY_W"}, {"brake", "KEY_S"}, {"hand", "KEY_SPACE"}, {"horn", "KEY_H"}, {"exit", "KEY_E"},
                {"limit", "KEY_CTRL_L"}, {"crouch", "KEY_CTRL_L"}, {"lights", "KEY_L"}, {"radio", "KEY_R"}, {"left", "KEY_A"}, {"right", "KEY_D"}};
        for (String[] p : k) KEYS.put(p[0], p[1]);
        String[] ids = {"fire", "aim", "cover", "jump", "act", "melee", "reload", "wheel", "run", "map", "pause",
                "gas", "brake", "hand", "horn", "exit", "limit", "lights", "radio", "left", "right", "crouch"};
        for (int i = 0; i < ids.length; i++) ICONS.put(ids[i], 40 + i);
    }

    /** Default layouts, kept in step with the launcher page. */
    // Layout v2: thumb arcs like modern mobile shooters. Right thumb: big fire with aim/jump/cover/reload
    // around it; secondary actions one step further in; left thumb: stick with sprint above it.
    private static final String DEF_FOOT = "[{\"id\":\"fire\",\"x\":87,\"y\":71,\"s\":21},{\"id\":\"aim\",\"x\":73.5,\"y\":84,\"s\":14},"
            + "{\"id\":\"cover\",\"x\":85,\"y\":40,\"s\":13},{\"id\":\"jump\",\"x\":74.5,\"y\":56,\"s\":13},"
            + "{\"id\":\"act\",\"x\":63,\"y\":46,\"s\":12},{\"id\":\"melee\",\"x\":62,\"y\":74,\"s\":12},"
            + "{\"id\":\"reload\",\"x\":95,\"y\":40,\"s\":11},{\"id\":\"wheel\",\"x\":92,\"y\":17,\"s\":11},"
            + "{\"id\":\"run\",\"x\":9,\"y\":40,\"s\":13},{\"id\":\"map\",\"x\":4.5,\"y\":10,\"s\":9},{\"id\":\"pause\",\"x\":10.5,\"y\":10,\"s\":9},{\"id\":\"crouch\",\"x\":20,\"y\":40,\"s\":12}]";
    private static final String DEF_CAR = "[{\"id\":\"gas\",\"x\":87,\"y\":71,\"s\":21},{\"id\":\"brake\",\"x\":73.5,\"y\":84,\"s\":15},"
            + "{\"id\":\"hand\",\"x\":74.5,\"y\":56,\"s\":13},{\"id\":\"horn\",\"x\":85,\"y\":40,\"s\":12},"
            + "{\"id\":\"exit\",\"x\":63,\"y\":46,\"s\":12},{\"id\":\"limit\",\"x\":95,\"y\":40,\"s\":10.5},"
            + "{\"id\":\"lights\",\"x\":92,\"y\":17,\"s\":10.5},{\"id\":\"radio\",\"x\":62,\"y\":74,\"s\":11},"
            + "{\"id\":\"map\",\"x\":4.5,\"y\":10,\"s\":9},{\"id\":\"pause\",\"x\":10.5,\"y\":10,\"s\":9},"
            + "{\"id\":\"left\",\"x\":9,\"y\":74,\"s\":20,\"steer\":1},{\"id\":\"right\",\"x\":24,\"y\":74,\"s\":20,\"steer\":1}]";

    public static JSONObject export(int id, String name, String mode, JSONArray layout, String steer) throws JSONException {
        if (layout == null || layout.length() == 0) layout = new JSONArray(mode.equals("car") ? DEF_CAR : DEF_FOOT);
        JSONArray elements = new JSONArray();
        boolean car = mode.equals("car");
        boolean stick = !car || !"btn".equals(steer);

        if (stick) {
            JSONObject st = new JSONObject();
            st.put("type", "STICK");
            st.put("shape", "CIRCLE");
            st.put("bindings", new JSONArray(new String[]{"KEY_W", "KEY_D", "KEY_S", "KEY_A"}));
            st.put("scale", STICK_SCALE);
            st.put("x", 0.15f);
            st.put("y", 0.71f);
            st.put("toggleSwitch", false);
            st.put("text", "");
            st.put("iconId", 0);
            elements.put(st);
        }

        for (int i = 0; i < layout.length(); i++) {
            JSONObject b = layout.getJSONObject(i);
            String bid = b.optString("id");
            if (b.optInt("steer", 0) == 1 && stick) continue;
            String key = KEYS.get(bid);
            if (key == null) continue;
            double size = b.optDouble("s", 10) * b.optDouble("sc", 100) / 100.0 * BUTTON_K;
            JSONObject e = new JSONObject();
            e.put("type", "BUTTON");
            e.put("shape", "CIRCLE");
            e.put("bindings", new JSONArray(new String[]{key, "NONE", "NONE", "NONE"}));
            e.put("scale", Math.round(size / BASE_SIZE * 100) / 100.0);
            e.put("x", b.optDouble("x", 50) / 100.0);
            e.put("y", b.optDouble("y", 50) / 100.0);
            e.put("toggleSwitch", bid.equals("aim"));
            e.put("text", "");
            e.put("iconId", ICONS.getOrDefault(bid, 0));
            elements.put(e);
        }

        JSONObject p = new JSONObject();
        p.put("id", id);
        p.put("name", name);
        p.put("cursorSpeed", 1);
        // our own colour instead of the engine theme accent (orange)
        p.put("customAccentEnabled", true);
        p.put("customAccentColor", 0xFFEFE9DF);
        p.put("elements", elements);
        return p;
    }
}
