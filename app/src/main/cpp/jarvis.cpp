#include <jni.h>
#include <llama.h>
#include <chat.h>
#include <atomic>
#include <memory>
#include <string>
#include <vector>
#include <stdexcept>
#include <algorithm>

static std::atomic<bool> cancelled{false};
struct Session {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    common_chat_templates_ptr templates;
    std::vector<llama_token> cached;
    ~Session() { templates.reset(); if (ctx) llama_free(ctx); if (model) llama_model_free(model); }
};
static void quiet(enum ggml_log_level, const char *, void *) {}
static std::string str(JNIEnv *e, jstring s) {
    jclass cls=e->FindClass("java/lang/String");
    jmethodID method=e->GetMethodID(cls,"getBytes","(Ljava/lang/String;)[B");
    jstring charset=e->NewStringUTF("UTF-8");
    auto bytes=(jbyteArray)e->CallObjectMethod(s,method,charset);
    if(!bytes) throw std::runtime_error("Textspeicher fehlt");
    std::string value(e->GetArrayLength(bytes),'\0');
    e->GetByteArrayRegion(bytes,0,value.size(),reinterpret_cast<jbyte*>(value.data()));
    e->DeleteLocalRef(bytes); e->DeleteLocalRef(charset); e->DeleteLocalRef(cls);
    return value;
}
static void error(JNIEnv *e,const char *s) { if(!e->ExceptionCheck()) e->ThrowNew(e->FindClass("java/lang/IllegalStateException"),s); }
extern "C" JNIEXPORT jlong JNICALL Java_de_jarvis_offline_inference_NativeBridge_load(JNIEnv *e,jobject,jstring path,jint context,jint threads) {
    try {
        llama_log_set(quiet,nullptr); llama_backend_init();
        std::unique_ptr<Session> s(new Session());
        auto mp=llama_model_default_params(); mp.n_gpu_layers=0; mp.load_mode=LLAMA_LOAD_MODE_MMAP; mp.progress_callback=[](float,void *) { return !cancelled.load(); };
#if defined(__ANDROID__) && defined(__aarch64__)
        // Keep quantized weights in the standard CPU buffers on Android ARM64.
        // This avoids relying on the Android-specific repack kernels.
        mp.use_extra_bufts = false;
#endif
        s->model=llama_model_load_from_file(str(e,path).c_str(),mp);
        if(!s->model) throw std::runtime_error("GGUF konnte nicht geladen werden. Modell, freien RAM und Architektur pruefen.");
        auto cp=llama_context_default_params(); cp.n_ctx=context; cp.n_batch=256; cp.n_ubatch=128;
        cp.abort_callback=[](void *) { return cancelled.load(); };
        cp.n_threads=threads; cp.n_threads_batch=threads; cp.flash_attn_type=LLAMA_FLASH_ATTN_TYPE_AUTO;
        s->ctx=llama_init_from_model(s->model,cp);
        if(!s->ctx) throw std::runtime_error("Kontext konnte nicht angelegt werden. Kontextlaenge reduzieren.");
        if(!llama_model_chat_template(s->model,nullptr)) throw std::runtime_error("GGUF besitzt kein Chattemplate. Bitte ein Instruct-Modell verwenden.");
        s->templates=common_chat_templates_init(s->model,"");
        return reinterpret_cast<jlong>(s.release());
    } catch(const std::exception &x) { error(e,x.what()); return 0; }
}
extern "C" JNIEXPORT void JNICALL Java_de_jarvis_offline_inference_NativeBridge_cancel(JNIEnv*,jobject) { cancelled=true; }
extern "C" JNIEXPORT void JNICALL Java_de_jarvis_offline_inference_NativeBridge_resetCancel(JNIEnv*,jobject) { cancelled=false; }
extern "C" JNIEXPORT void JNICALL Java_de_jarvis_offline_inference_NativeBridge_unload(JNIEnv*,jobject,jlong h) { delete reinterpret_cast<Session*>(h); }
extern "C" JNIEXPORT void JNICALL Java_de_jarvis_offline_inference_NativeBridge_generate(JNIEnv *e,jobject,jlong h,jobjectArray roles,jobjectArray texts,jfloat temperature,jint limit,jobject callback) {
    auto *s=reinterpret_cast<Session*>(h);
    try {
        if(!s) throw std::runtime_error("Kein Modell geladen");
        common_chat_templates_inputs input; input.use_jinja=true; input.enable_thinking=false;
        for(int i=0;i<e->GetArrayLength(roles);++i) {
            auto r=(jstring)e->GetObjectArrayElement(roles,i); auto t=(jstring)e->GetObjectArrayElement(texts,i);
            common_chat_msg m; m.role=str(e,r); m.content=str(e,t); input.messages.push_back(m);
            e->DeleteLocalRef(r); e->DeleteLocalRef(t);
        }
        std::string prompt=common_chat_templates_apply(s->templates.get(),input).prompt.str();
        auto *v=llama_model_get_vocab(s->model);
        int n=-llama_tokenize(v,prompt.data(),prompt.size(),nullptr,0,true,true);
        if(n<=0 || n+limit>(int)llama_n_ctx(s->ctx)) throw std::runtime_error("Kontext ist voll. Neue Unterhaltung starten oder Kontextlaenge erhoehen.");
        std::vector<llama_token> tokens(n); llama_tokenize(v,prompt.data(),prompt.size(),tokens.data(),n,true,true);
        auto memory=llama_get_memory(s->ctx);
        // Always evaluate at least the last prompt token to obtain fresh logits.
        const auto reusable=std::mismatch(tokens.begin(),tokens.end()-1,s->cached.begin(),s->cached.end());
        int prefix=static_cast<int>(reusable.first-tokens.begin());
        if (prefix==0 || (prefix<int(s->cached.size()) && !llama_memory_seq_rm(memory,0,prefix,-1))) {
            // Recurrent/hybrid contexts can reject a partial rollback.
            llama_memory_clear(memory,true);
            prefix=0;
        }
        s->cached.resize(prefix);
        for(int i=prefix;i<n && !cancelled;i+=256) {
            const int count=std::min(256,n-i);
            auto batch=llama_batch_get_one(tokens.data()+i,count);
            if(llama_decode(s->ctx,batch)!=0) {
                s->cached.clear();
                if(cancelled) return;
                throw std::runtime_error("Inferenz fehlgeschlagen. Freien Speicher pruefen.");
            }
            s->cached.insert(s->cached.end(),tokens.begin()+i,tokens.begin()+i+count);
        }
        if(cancelled) return;
        using Sampler=std::unique_ptr<llama_sampler,decltype(&llama_sampler_free)>;
        Sampler sampler(llama_sampler_chain_init(llama_sampler_chain_default_params()),llama_sampler_free);
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_penalties(llama_vocab_n_tokens(v), 64, 1.12f, 0.10f, 0.0f));
        if(temperature<=0) llama_sampler_chain_add(sampler.get(),llama_sampler_init_greedy());
        else { llama_sampler_chain_add(sampler.get(),llama_sampler_init_top_k(40)); llama_sampler_chain_add(sampler.get(),llama_sampler_init_top_p(0.9f,1)); llama_sampler_chain_add(sampler.get(),llama_sampler_init_temp(temperature)); llama_sampler_chain_add(sampler.get(),llama_sampler_init_dist(LLAMA_DEFAULT_SEED)); }
        jclass cl=e->GetObjectClass(callback); jmethodID method=e->GetMethodID(cl,"onBytes","([B)Z");
        if(!method) return;
        for(int i=0;i<limit && !cancelled;++i) {
            auto token=llama_sampler_sample(sampler.get(),s->ctx,-1);
            if(llama_vocab_is_eog(v,token)) break;
            std::vector<char> piece(256); int len=llama_token_to_piece(v,token,piece.data(),piece.size(),0,false);
            if(len<0) { piece.resize(-len); len=llama_token_to_piece(v,token,piece.data(),piece.size(),0,false); }
            if(len>0) {
                jbyteArray bytes=e->NewByteArray(len); e->SetByteArrayRegion(bytes,0,len,reinterpret_cast<const jbyte*>(piece.data()));
                bool keep=e->CallBooleanMethod(callback,method,bytes); e->DeleteLocalRef(bytes);
                if(e->ExceptionCheck() || !keep) break;
            }
            if(cancelled) break;
            if(llama_decode(s->ctx,llama_batch_get_one(&token,1))!=0) {
                s->cached.clear();
                if(cancelled) return;
                throw std::runtime_error("Tokenberechnung fehlgeschlagen");
            }
            s->cached.push_back(token);
        }
    } catch(const std::exception &x) { if(s) s->cached.clear(); error(e,x.what()); }
}
