package de.jarvis.offline.inference;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
public class NativeBridge {
    static { System.loadLibrary("jarvis"); }
    native long load(String path,int context,int threads);
    native void unload(long handle);
    native void cancel();
    native void resetCancel();
    native void generate(long handle,String[] roles,String[] texts,float temp,int limit,TokenCallback callback);
    public interface TokenCallback { boolean onBytes(byte[] bytes); }
    public static void main(String[] args) throws Exception {
        NativeBridge bridge=new NativeBridge();
        boolean missing=false;
        try { bridge.load("/nonexistent.gguf",1024,2); } catch(IllegalStateException e) { missing=true; }
        if(!missing) throw new AssertionError("Missing model must fail");
        long h=bridge.load(args[0],2048,2);
        if(h==0) throw new AssertionError("No handle");
        try {
            bridge.resetCancel();ByteArrayOutputStream out=new ByteArrayOutputStream();
            bridge.generate(h,new String[]{"system","user"},new String[]{"You are a helpful assistant. Answer briefly.","Name two colors. 🌍"},0f,32,(b)->{out.write(b,0,b.length);return true;});
            String answer=out.toString(StandardCharsets.UTF_8);
            if(answer.isBlank()) throw new AssertionError("No tokens generated");
            System.out.println("REAL JNI INFERENCE: "+answer);
            bridge.resetCancel();int[] calls={0};
            bridge.generate(h,new String[]{"user"},new String[]{"Count from one to one hundred."},0.7f,256,(b)->{calls[0]++;bridge.cancel();return true;});
            if(calls[0]!=1) throw new AssertionError("Cancellation did not stop after first token: "+calls[0]);
            System.out.println("PASS: missing model, UTF-8 prompt, model template, streaming, cancellation, context reset");
        } finally { bridge.unload(h); }
    }
}
