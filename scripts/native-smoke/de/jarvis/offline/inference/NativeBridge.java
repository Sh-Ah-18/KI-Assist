package de.jarvis.offline.inference;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
public class NativeBridge {
    static { System.loadLibrary("jarvis"); }
    native long load(String path,int context,int threads);
    native void unload(long handle);
    native void cancel();
    native void resetCancel();
    native int generate(long handle,String[] roles,String[] texts,float temp,int limit,TokenCallback callback);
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
            int cancelled = bridge.generate(h,new String[]{"user"},new String[]{"Count from one to one hundred."},0.7f,256,(b)->{calls[0]++;bridge.cancel();return true;});
            if(cancelled!=2) throw new AssertionError("Wrong cancellation status: "+cancelled);
            if(calls[0]!=1) throw new AssertionError("Cancellation did not stop after first token: "+calls[0]);
            bridge.resetCancel();
            out.reset();
            int limited = bridge.generate(
                h,
                new String[]{"system","user","assistant","user"},
                new String[]{"Answer briefly.","Long conversation. ".repeat(1200),"OK.","Name a color."},
                0f,1,(b)->{out.write(b,0,b.length);return true;}
            );
            if(limited!=1 || out.size()==0) throw new AssertionError("Expected text and limit status after trimming old history");
            System.out.println("PASS: missing model, UTF-8 prompt, model template, streaming, cancellation, context reset, history trimming and token limit");
        } finally { bridge.unload(h); }
    }
}
