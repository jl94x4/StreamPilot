package com.servermanagerportal.mediaplayer.compat;

import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * What is left of Capacitor's PluginCall once there is no page: a bag of options with typed getters. Native code
 * calls the old plugin methods with one of these; resolve / reject go to the optional {@link Result} or nowhere.
 * (Getters copied from Capacitor 6, MIT.)
 */
public class PluginCall {
    public interface Result {
        void resolve(JSObject data);
        void reject(String message);
    }

    private final JSObject data;
    private final Result result;

    public PluginCall(JSObject data) { this(data, null); }
    public PluginCall(JSObject data, @Nullable Result result) {
        this.data = data == null ? new JSObject() : data;
        this.result = result;
    }

    public void resolve(JSObject d) { if (result != null) result.resolve(d); }
    public void resolve() { resolve(new JSObject()); }
    public void reject(String msg, String code, Exception ex, JSObject d) { if (result != null) result.reject(msg); }
    public void reject(String msg, Exception ex, JSObject d) { reject(msg, null, ex, d); }
    public void reject(String msg, String code, JSObject d) { reject(msg, code, null, d); }
    public void reject(String msg, String code, Exception ex) { reject(msg, code, ex, null); }
    public void reject(String msg, JSObject d) { reject(msg, null, null, d); }
    public void reject(String msg, Exception ex) { reject(msg, null, ex, null); }
    public void reject(String msg, String code) { reject(msg, code, null, null); }
    public void reject(String msg) { reject(msg, null, null, null); }
    public void unimplemented() { reject("not implemented"); }
    public void unimplemented(String msg) { reject(msg); }
    public void unavailable() { reject("not available"); }
    public void unavailable(String msg) { reject(msg); }

    public JSObject getData() {
        return this.data;
    }

    @Nullable
    public String getString(String name) {
        return this.getString(name, null);
    }

    @Nullable
    public String getString(String name, @Nullable String defaultValue) {
        Object value = this.data.opt(name);
        if (value == null) {
            return defaultValue;
        }

        if (value instanceof String) {
            return (String) value;
        }
        return defaultValue;
    }

    @Nullable
    public Integer getInt(String name) {
        return this.getInt(name, null);
    }

    @Nullable
    public Integer getInt(String name, @Nullable Integer defaultValue) {
        Object value = this.data.opt(name);
        if (value == null) {
            return defaultValue;
        }

        if (value instanceof Integer) {
            return (Integer) value;
        }
        return defaultValue;
    }

    @Nullable
    public Long getLong(String name) {
        return this.getLong(name, null);
    }

    @Nullable
    public Long getLong(String name, @Nullable Long defaultValue) {
        Object value = this.data.opt(name);
        if (value == null) {
            return defaultValue;
        }

        if (value instanceof Long) {
            return (Long) value;
        }
        return defaultValue;
    }

    @Nullable
    public Float getFloat(String name) {
        return this.getFloat(name, null);
    }

    @Nullable
    public Float getFloat(String name, @Nullable Float defaultValue) {
        Object value = this.data.opt(name);
        if (value == null) {
            return defaultValue;
        }

        if (value instanceof Float) {
            return (Float) value;
        }
        if (value instanceof Double) {
            return ((Double) value).floatValue();
        }
        if (value instanceof Integer) {
            return ((Integer) value).floatValue();
        }
        return defaultValue;
    }

    @Nullable
    public Double getDouble(String name) {
        return this.getDouble(name, null);
    }

    @Nullable
    public Double getDouble(String name, @Nullable Double defaultValue) {
        Object value = this.data.opt(name);
        if (value == null) {
            return defaultValue;
        }

        if (value instanceof Double) {
            return (Double) value;
        }
        if (value instanceof Float) {
            return ((Float) value).doubleValue();
        }
        if (value instanceof Integer) {
            return ((Integer) value).doubleValue();
        }
        return defaultValue;
    }

    @Nullable
    public Boolean getBoolean(String name) {
        return this.getBoolean(name, null);
    }

    @Nullable
    public Boolean getBoolean(String name, @Nullable Boolean defaultValue) {
        Object value = this.data.opt(name);
        if (value == null) {
            return defaultValue;
        }

        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        return defaultValue;
    }

    public JSObject getObject(String name) {
        return this.getObject(name, null);
    }

    @Nullable
    public JSObject getObject(String name, JSObject defaultValue) {
        Object value = this.data.opt(name);
        if (value == null) {
            return defaultValue;
        }

        if (value instanceof JSONObject) {
            try {
                return JSObject.fromJSONObject((JSONObject) value);
            } catch (JSONException ex) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    public JSArray getArray(String name) {
        return this.getArray(name, null);
    }

    /**
     * Get a JSONArray and turn it into a JSArray
     * @param name
     * @param defaultValue
     * @return
     */
    @Nullable
    public JSArray getArray(String name, JSArray defaultValue) {
        Object value = this.data.opt(name);
        if (value == null) {
            return defaultValue;
        }

        if (value instanceof JSONArray) {
            try {
                JSONArray valueArray = (JSONArray) value;
                List<Object> items = new ArrayList<>();
                for (int i = 0; i < valueArray.length(); i++) {
                    items.add(valueArray.get(i));
                }
                return new JSArray(items.toArray());
            } catch (JSONException ex) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    public boolean hasOption(String name) {
        return this.data.has(name);
    }
}
