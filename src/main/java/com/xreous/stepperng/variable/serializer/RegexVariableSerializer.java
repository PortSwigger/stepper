package com.xreous.stepperng.variable.serializer;

import com.xreous.stepperng.variable.RegexVariable;
import com.xreous.stepperng.variable.transform.TransformChain;
import com.google.gson.*;

import java.lang.reflect.Type;

public class RegexVariableSerializer implements JsonSerializer<RegexVariable>, JsonDeserializer<RegexVariable> {
    @Override
    public RegexVariable deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context) throws JsonParseException {
        JsonObject jsonObject = json.getAsJsonObject();
        RegexVariable stepVariable = new RegexVariable();
        stepVariable.setIdentifier(jsonObject.get("identifier") != null ? jsonObject.get("identifier").getAsString() : "" );
        if(jsonObject.has("value")) {
            stepVariable.setValue(jsonObject.get("value").getAsString());
        }
        // Before setCondition so any re-capture already uses the chain. The stored value is the
        // transformed value and is not transformed again.
        if (jsonObject.has("transforms")) stepVariable.setTransforms(TransformChain.fromJson(jsonObject.get("transforms")));
        stepVariable.setCondition(jsonObject.get("pattern") != null ? jsonObject.get("pattern").getAsString() : "" );
        if(jsonObject.has("published")) stepVariable.setPublished(jsonObject.get("published").getAsBoolean());
        return stepVariable;
    }

    @Override
    public JsonElement serialize(RegexVariable src, Type typeOfSrc, JsonSerializationContext context) {
        JsonObject obj = new JsonObject();
        obj.addProperty("type", src.getType());
        obj.addProperty("identifier", src.getIdentifier());
        obj.addProperty("value", src.getValue());
        obj.addProperty("pattern", src.getConditionText());
        if (src.isPublished()) obj.addProperty("published", true);
        // Only written when set, so exports of sequences without transforms are unchanged.
        if (!src.getTransforms().isEmpty()) obj.add("transforms", src.getTransforms().toJson());
        return obj;
    }
}
