package ar.fenix52;

import android.content.res.AssetManager;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

final class Profile {
    static final String FILE = "B5252S-92.json";
    static final Locale RU = new Locale("ru","RU");
    final byte[] source;
    final String revision, sha;
    final Map<String,JSONObject> fields = new LinkedHashMap<>();
    final JSONArray dtc, substitutions;
    final JSONObject faults,catalog;

    private static byte[] load(AssetManager assets, String name) throws IOException {
        try (InputStream in=assets.open(name); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] buffer=new byte[4096];
            for(int n; (n=in.read(buffer))>0;) out.write(buffer,0,n);
            return out.toByteArray();
        }
    }

    Profile(AssetManager assets) throws Exception {
        source=load(assets,FILE);
        StringBuilder hash=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(source)) hash.append(String.format(Locale.US,"%02x",b&255));
        sha=hash.toString();
        JSONObject data=new JSONObject(new String(source, StandardCharsets.UTF_8));
        revision=data.getString("revision");
        dtc=data.getJSONArray("dtc");
        substitutions=data.getJSONArray("substitutions");
        catalog=new JSONObject(new String(load(assets,"catalog.json"),StandardCharsets.UTF_8));
        faults=new JSONObject(new String(load(assets,"faults.json"),StandardCharsets.UTF_8));
        JSONArray params=data.getJSONArray("parameters");
        for(int i=0;i<params.length();i++) {
            JSONObject p=params.getJSONObject(i);
            fields.put(p.getString("id"),p);
        }
    }

    int raw(String id, byte[] b) {
        JSONObject p=fields.get(id);
        JSONArray indices=p.optJSONArray("indices");
        int n=b[indices.optInt(0)]&255;
        if(indices.length()==2) n=n*256+(b[indices.optInt(1)]&255);
        switch(p.optString("encoding")) {
            case "s8": return (byte)n;
            case "s16_be": return (short)n;
            default: return n;
        }
    }

    double value(String id, byte[] b) {
        JSONObject c=fields.get(id).optJSONObject("conversion");
        int n=raw(id,b);
        return c==null ? n : n*c.optDouble("factor")+c.optDouble("offset");
    }

    boolean substituted(String id, byte[] b) {
        int index=fields.get(id).optInt("substitution_index",-1);
        for(int i=0;i<substitutions.length();i++) {
            JSONObject s=substitutions.optJSONObject(i);
            if(index==s.optInt("index"))
                return (b[s.optInt("stored")]&b[s.optInt("condition")]&s.optInt("mask"))!=0;
        }
        return false;
    }

    String number(String id, byte[] b) {
        int digits=fields.get(id).optString("format").equals("F2")?2:
                fields.get(id).optString("format").equals("F1")?1:0;
        return String.format(RU,"%."+digits+"f",value(id,b));
    }

    String text(String id,byte[] b) {
        JSONObject p=fields.get(id);
        int n=raw(id,b);
        JSONObject labels=p.optJSONObject("value_labels");
        if(labels!=null) return labels.optString(String.valueOf(n),n+" RAW");
        if(p.optJSONObject("conversion")!=null)
            return number(id,b)+" "+p.optString("unit")+(substituted(id,b)?" · подстановка":"");
        JSONArray bits=p.optJSONArray("bit_labels");
        if(bits!=null) {
            StringJoiner result=new StringJoiner(" · ");
            for(int i=0;i<bits.length();i++) {
                JSONObject bit=bits.optJSONObject(i);
                boolean set=(n&bit.optInt("mask"))!=0;
                result.add(bit.optString(set?"on":"off",bit.optString("name")+(set?" вкл":" выкл")));
            }
            return result.toString();
        }
        return n+" RAW";
    }

    String errors(byte[] b, boolean stored) {
        StringJoiner result=new StringJoiner("\n");
        for(int i=0;i<dtc.length();i++) {
            JSONObject d=dtc.optJSONObject(i);
            if((b[d.optInt(stored?"stored_index":"condition_index")]&d.optInt("mask"))!=0) {
                String code=d.optString("code");
                result.add(code+"  "+faults.optString(code,""));
            }
        }
        return result.length()==0?"Нет":result.toString();
    }
}

