package com.servermanagerportal.mediaplayer;

import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * A JSONObject whose put() never throws (no checked JSONException at each of the player's event fields).
 */
public class EventData extends JSONObject {

    public EventData() {
        super();
    }

    public EventData(String json) throws JSONException {
        super(json);
    }

    public EventData(JSONObject obj, String[] names) throws JSONException {
        super(obj, names);
    }

    /**
     * Convert a pathetic JSONObject into a EventData
     * @param obj
     */
    public static EventData fromJSONObject(JSONObject obj) throws JSONException {
        Iterator<String> keysIter = obj.keys();
        List<String> keys = new ArrayList<>();
        while (keysIter.hasNext()) {
            keys.add(keysIter.next());
        }

        return new EventData(obj, keys.toArray(new String[keys.size()]));
    }

    @Override
    @Nullable
    public String getString(String key) {
        return getString(key, null);
    }

    @Nullable
    public String getString(String key, @Nullable String defaultValue) {
        try {
            String value = super.getString(key);
            if (!super.isNull(key)) {
                return value;
            }
        } catch (JSONException ex) {}
        return defaultValue;
    }

    @Nullable
    public Integer getInteger(String key) {
        return getInteger(key, null);
    }

    @Nullable
    public Integer getInteger(String key, @Nullable Integer defaultValue) {
        try {
            return super.getInt(key);
        } catch (JSONException e) {}
        return defaultValue;
    }

    @Nullable
    public Boolean getBoolean(String key, @Nullable Boolean defaultValue) {
        try {
            return super.getBoolean(key);
        } catch (JSONException e) {}
        return defaultValue;
    }

    @Nullable
    public EventData getEventData(String name) {
        try {
            return getEventData(name, null);
        } catch (JSONException e) {}
        return null;
    }

    @Nullable
    public EventData getEventData(String name, @Nullable EventData defaultValue) throws JSONException {
        try {
            Object obj = get(name);
            if (obj instanceof JSONObject) {
                Iterator<String> keysIter = ((JSONObject) obj).keys();
                List<String> keys = new ArrayList<>();
                while (keysIter.hasNext()) {
                    keys.add(keysIter.next());
                }

                return new EventData((JSONObject) obj, keys.toArray(new String[keys.size()]));
            }
        } catch (JSONException ex) {}
        return defaultValue;
    }

    @Override
    public EventData put(String key, boolean value) {
        try {
            super.put(key, value);
        } catch (JSONException ex) {}
        return this;
    }

    @Override
    public EventData put(String key, int value) {
        try {
            super.put(key, value);
        } catch (JSONException ex) {}
        return this;
    }

    @Override
    public EventData put(String key, long value) {
        try {
            super.put(key, value);
        } catch (JSONException ex) {}
        return this;
    }

    @Override
    public EventData put(String key, double value) {
        try {
            super.put(key, value);
        } catch (JSONException ex) {}
        return this;
    }

    @Override
    public EventData put(String key, Object value) {
        try {
            super.put(key, value);
        } catch (JSONException ex) {}
        return this;
    }

    public EventData put(String key, String value) {
        try {
            super.put(key, value);
        } catch (JSONException ex) {}
        return this;
    }

}
