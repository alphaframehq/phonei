package com.phonei.app;

import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/** Strict model-only loader. The caller supplies a reviewed pinned digest; never fetches data. */
final class KeywordArtifact {
    static final int MAX_BYTES=250_000;
    static KeywordModel load(InputStream in,String expectedSha256,boolean requireSyntheticGate)throws IOException{
        try{
            JSONObject j=checked(in,expectedSha256,requireSyntheticGate,KeywordModel.SCHEMA);
            JSONArray raw=j.getJSONArray("layers");if(raw.length()!=3)throw new IOException("Model layer count mismatch");
            KeywordModel.Layer[] layers=new KeywordModel.Layer[3];int[] dims={740,64,32,3};
            for(int i=0;i<3;i++)layers[i]=dense(raw.getJSONObject(i),dims[i],dims[i+1]);
            return new KeywordModel(floats(j.getJSONArray("mean"),740),floats(j.getJSONArray("std"),740),layers,
                (float)j.getDouble("wake_threshold"),j.getInt("consecutive_windows"));
        }catch(IOException failed){throw failed;}catch(Exception malformed){throw new IOException("Invalid model data",malformed);}
    }
    static TemporalKeywordModel loadTemporal(InputStream in,String expectedSha256,boolean requireSyntheticGate)throws IOException{
        try{
            JSONObject j=checked(in,expectedSha256,requireSyntheticGate,TemporalKeywordModel.SCHEMA);
            if(!"global_mean_max".equals(j.getString("pooling")))throw new IOException("Temporal pooling mismatch");
            JSONArray raw=j.getJSONArray("layers");if(raw.length()!=4)throw new IOException("Temporal layer count mismatch");
            TemporalKeywordModel.Conv[] conv=new TemporalKeywordModel.Conv[3];int[] widths={20,24,32,48};
            for(int i=0;i<3;i++){
                JSONObject l=raw.getJSONObject(i);int dilation=1<<i;
                if(!"conv1d".equals(l.getString("type"))||l.getInt("kernel")!=5||l.getInt("dilation")!=dilation
                    ||l.getInt("stride")!=1||l.getInt("padding")!=2*dilation
                    ||l.getInt("input")!=widths[i]||l.getInt("output")!=widths[i+1])throw new IOException("Temporal convolution mismatch");
                byte[] weights=Base64.getDecoder().decode(l.getString("weights_int8_base64"));
                conv[i]=new TemporalKeywordModel.Conv(widths[i],widths[i+1],dilation,weights,
                    (float)l.getDouble("scale"),floats(l.getJSONArray("bias"),widths[i+1]));
            }
            JSONObject last=raw.getJSONObject(3);
            if(!"dense".equals(last.getString("type")))throw new IOException("Temporal output mismatch");
            return new TemporalKeywordModel(floats(j.getJSONArray("mean"),740),floats(j.getJSONArray("std"),740),
                conv,dense(last,96,3),(float)j.getDouble("wake_threshold"),j.getInt("consecutive_windows"));
        }catch(IOException failed){throw failed;}catch(Exception malformed){throw new IOException("Invalid temporal model data",malformed);}
    }
    private static KeywordModel.Layer dense(JSONObject l,int input,int output)throws JSONException,IOException{
        if(l.getInt("input")!=input||l.getInt("output")!=output)throw new IOException("Layer dimensions mismatch");
        byte[] weights=Base64.getDecoder().decode(l.getString("weights_int8_base64"));
        return new KeywordModel.Layer(input,output,weights,(float)l.getDouble("scale"),floats(l.getJSONArray("bias"),output));
    }
    private static JSONObject checked(InputStream in,String expectedSha256,boolean requireSyntheticGate,String schema)throws Exception{
        if(in==null||expectedSha256==null||!expectedSha256.matches("[a-f0-9]{64}"))throw new IOException("No pinned model digest");
        try(InputStream source=in;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] chunk=new byte[8192];int n;
            while((n=source.read(chunk))!=-1){if(n==0)continue;if(out.size()+n>MAX_BYTES)throw new IOException("Oversized model");out.write(chunk,0,n);}
            byte[] bytes=out.toByteArray();
            if(!hex(MessageDigest.getInstance("SHA-256").digest(bytes)).equals(expectedSha256))throw new IOException("Model digest mismatch");
            JSONObject j=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
            if(!schema.equals(j.getString("schema"))||j.getInt("sample_rate")!=16000
                ||j.getInt("window_samples")!=24000||j.getInt("frame_samples")!=400||j.getInt("hop_samples")!=160
                ||j.getInt("fft")!=512||j.getInt("frames")!=148||j.getInt("mel_bands")!=40
                ||j.getInt("mel_low_hz")!=125||j.getInt("mel_high_hz")!=7500||j.getDouble("log_epsilon")!=1e-10
                ||j.getInt("pool_time")!=4||j.getInt("pool_frequency")!=2||j.getInt("input_features")!=740
                ||j.getInt("normalize_clip")!=8||j.getBoolean("default_enabled")
                ||(requireSyntheticGate&&!j.getBoolean("synthetic_gate_passed")))throw new IOException("Incompatible or unvalidated model");
            JSONArray labels=j.getJSONArray("classes");
            if(labels.length()!=3||!"wake".equals(labels.getString(0))||!"unknown".equals(labels.getString(1))||!"silence".equals(labels.getString(2)))
                throw new IOException("Model label mismatch");
            return j;
        }
    }
    private static float[] floats(JSONArray a,int length)throws JSONException,IOException{
        if(a.length()!=length)throw new IOException("Model array length mismatch");
        float[] result=new float[length];for(int i=0;i<length;i++){result[i]=(float)a.getDouble(i);if(!Float.isFinite(result[i]))throw new IOException("Non-finite model array");}
        return result;
    }
    private static String hex(byte[] bytes){
        StringBuilder b=new StringBuilder(bytes.length*2);for(byte n:bytes){int value=n&255;b.append(Character.forDigit(value>>4,16)).append(Character.forDigit(value&15,16));}
        return b.toString();
    }
    private KeywordArtifact(){}
}
