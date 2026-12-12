#include <jni.h>
#include <llama.h>
#include <chat.h>
#include <atomic>
#include <chrono>
#include <memory>
#include <string>
#include <vector>
#include <stdexcept>
#include <algorithm>
#include <limits>
#include <utility>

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
extern "C" JNIEXPORT jlong JNICALL Java_de_jarvis_offline_inference_NativeBridge_load(
    JNIEnv *e, jobject, jstring path, jint context, jint threads, jlongArray load_stats) {
    try {
        using Clock = std::chrono::steady_clock;
        const auto start = Clock::now();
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
        const auto setup_start = Clock::now();
        auto cp=llama_context_default_params(); cp.n_ctx=context; cp.n_batch=256; cp.n_ubatch=128;
        cp.abort_callback=[](void *) { return cancelled.load(); };
        cp.n_threads=threads; cp.n_threads_batch=threads; cp.flash_attn_type=LLAMA_FLASH_ATTN_TYPE_AUTO;
        s->ctx=llama_init_from_model(s->model,cp);
        if(!s->ctx) throw std::runtime_error("Kontext konnte nicht angelegt werden. Kontextlaenge reduzieren.");
        if(!llama_model_chat_template(s->model,nullptr)) throw std::runtime_error("GGUF besitzt kein Chattemplate. Bitte ein Instruct-Modell verwenden.");
        s->templates=common_chat_templates_init(s->model,"");
        const jlong stats[] = {
            std::chrono::duration_cast<std::chrono::milliseconds>(setup_start - start).count(),
            std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - setup_start).count()
        };
        e->SetLongArrayRegion(load_stats, 0, 2, stats);
        if (e->ExceptionCheck()) return 0;
        return reinterpret_cast<jlong>(s.release());
    } catch(const std::exception &x) { error(e,x.what()); return 0; }
}
extern "C" JNIEXPORT void JNICALL Java_de_jarvis_offline_inference_NativeBridge_cancel(JNIEnv*,jobject) { cancelled=true; }
extern "C" JNIEXPORT void JNICALL Java_de_jarvis_offline_inference_NativeBridge_resetCancel(JNIEnv*,jobject) { cancelled=false; }
extern "C" JNIEXPORT void JNICALL Java_de_jarvis_offline_inference_NativeBridge_unload(JNIEnv*,jobject,jlong h) { delete reinterpret_cast<Session*>(h); }
extern "C" JNIEXPORT void JNICALL Java_de_jarvis_offline_inference_NativeBridge_setThreads(
    JNIEnv *e, jobject, jlong h, jint threads) {
    auto *session = reinterpret_cast<Session *>(h);
    if (!session || threads < 1) {
        error(e, "Die Inferenz-Threads konnten nicht eingestellt werden.");
        return;
    }
    llama_set_n_threads(session->ctx, threads, threads);
}

namespace {
enum class GenerationEnd : jint {
    completed = 0,
    limit_reached = 1,
    cancelled = 2,
    callback_stopped = 3,
};

std::vector<llama_token> tokenize(Session &session, const common_chat_templates_inputs &input) {
    const std::string prompt = common_chat_templates_apply(session.templates.get(), input).prompt.str();
    const auto *vocab = llama_model_get_vocab(session.model);
    if (prompt.size() > std::numeric_limits<int32_t>::max()) {
        throw std::runtime_error("Diese Anfrage ist zu lang.");
    }
    const auto length = static_cast<int32_t>(prompt.size());
    const int32_t required = llama_tokenize(vocab, prompt.data(), length, nullptr, 0, true, true);
    if (required >= 0 || required == std::numeric_limits<int32_t>::min()) {
        throw std::runtime_error("Der Gesprächstext konnte nicht verarbeitet werden.");
    }
    std::vector<llama_token> tokens(-required);
    if (llama_tokenize(vocab, prompt.data(), length, tokens.data(), -required, true, true) != -required) {
        throw std::runtime_error("Der Gesprächstext konnte nicht verarbeitet werden.");
    }
    return tokens;
}

bool drop_oldest_turn(common_chat_templates_inputs &input, bool keep_previous_turn = false) {
    auto &messages = input.messages;
    const auto first_user = std::find_if(messages.begin(), messages.end(),
        [](const common_chat_msg &message) { return message.role == "user"; });
    if (first_user == messages.end()) return false;
    const auto next_user = std::find_if(first_user + 1, messages.end(),
        [](const common_chat_msg &message) { return message.role == "user"; });
    if (next_user == messages.end()) return false;
    if (keep_previous_turn && std::none_of(next_user + 1, messages.end(),
        [](const common_chat_msg &message) { return message.role == "user"; })) return false;

    // Preserve the system prompt and the current request. Older messages
    // are removed as complete turns so chat-template roles stay aligned.
    messages.erase(first_user, next_user);
    return true;
}

int shared_prefix(const Session &session, const std::vector<llama_token> &tokens) {
    // At least the final prompt token is decoded again to obtain fresh logits.
    return static_cast<int>(std::mismatch(tokens.begin(), tokens.end() - 1,
        session.cached.begin(), session.cached.end()).first - tokens.begin());
}

void reduce_uncached_prompt(Session &session, common_chat_templates_inputs &input,
                            std::vector<llama_token> &tokens) {
    const int prompt_target = static_cast<int>(llama_n_batch(session.ctx));
    const bool may_need_full_reset =
        llama_model_is_recurrent(session.model) || llama_model_is_hybrid(session.model);
    auto estimated_work = [&](const std::vector<llama_token> &candidate) {
        const int prefix = shared_prefix(session, candidate);
        const bool prefix_reusable = !may_need_full_reset || prefix == static_cast<int>(session.cached.size());
        return static_cast<int>(candidate.size()) - (prefix_reusable ? prefix : 0);
    };

    // Preserve the longest history within a single prefill batch when
    // possible. Never discard an older turn if doing so would cost more
    // decoding by breaking the already computed prefix. Keep the nearest
    // exchange so follow-up questions and "Fortsetzen" still have an answer
    // to refer to even when that exchange takes more than one batch.
    int best_work = estimated_work(tokens);
    while (best_work > prompt_target && !cancelled && drop_oldest_turn(input, true)) {
        auto shorter = tokenize(session, input);
        const int work = estimated_work(shorter);
        if (work < best_work) {
            tokens = std::move(shorter);
            best_work = work;
        }
    }
}
}

extern "C" JNIEXPORT jint JNICALL Java_de_jarvis_offline_inference_NativeBridge_generate(
    JNIEnv *e, jobject, jlong h, jobjectArray roles, jobjectArray texts, jfloat temperature,
    jint requested_limit, jboolean fast_prompt, jstring grammar, jintArray prompt_stats, jobject callback) {
    auto *s = reinterpret_cast<Session *>(h);
    try {
        const auto prompt_start = std::chrono::steady_clock::now();
        if (!s) throw std::runtime_error("Kein Modell geladen");
        if (requested_limit < 1) throw std::runtime_error("Ungültiges Antwortlimit");

        common_chat_templates_inputs input;
        input.use_jinja = true;
        input.enable_thinking = false;
        for (int i = 0; i < e->GetArrayLength(roles); ++i) {
            auto role = static_cast<jstring>(e->GetObjectArrayElement(roles, i));
            auto text = static_cast<jstring>(e->GetObjectArrayElement(texts, i));
            common_chat_msg message;
            message.role = str(e, role);
            message.content = str(e, text);
            input.messages.push_back(message);
            e->DeleteLocalRef(role);
            e->DeleteLocalRef(text);
        }

        const int context_tokens = static_cast<int>(llama_n_ctx(s->ctx));
        const int response_reserve = std::min(requested_limit, std::max(128, context_tokens / 4));
        auto tokens = tokenize(*s, input);
        while (tokens.size() > static_cast<size_t>(context_tokens - response_reserve) &&
               !cancelled && drop_oldest_turn(input)) {
            tokens = tokenize(*s, input);
        }
        if (fast_prompt) reduce_uncached_prompt(*s, input, tokens);
        if (cancelled) return static_cast<jint>(GenerationEnd::cancelled);

        const int prompt_tokens = static_cast<int>(tokens.size());
        const int limit = std::min(requested_limit, context_tokens - prompt_tokens);
        if (limit < std::min(requested_limit, 32)) {
            throw std::runtime_error("Diese Anfrage passt nicht in den Modellkontext. Kürze die Eingabe oder vergrößere den Kontext.");
        }

        auto memory = llama_get_memory(s->ctx);
        int prefix = shared_prefix(*s, tokens);
        if (prefix == 0 || (prefix < static_cast<int>(s->cached.size()) && !llama_memory_seq_rm(memory, 0, prefix, -1))) {
            // Recurrent/hybrid contexts can reject a partial rollback.
            llama_memory_clear(memory, true);
            prefix = 0;
        }
        s->cached.resize(prefix);
        for (int i = prefix; i < prompt_tokens && !cancelled; i += 256) {
            const int count = std::min(256, prompt_tokens - i);
            auto batch = llama_batch_get_one(tokens.data() + i, count);
            if (llama_decode(s->ctx, batch) != 0) {
                s->cached.clear();
                if (cancelled) return static_cast<jint>(GenerationEnd::cancelled);
                throw std::runtime_error("Inferenz fehlgeschlagen. Freien Speicher prüfen.");
            }
            s->cached.insert(s->cached.end(), tokens.begin() + i, tokens.begin() + i + count);
        }
        if (cancelled) return static_cast<jint>(GenerationEnd::cancelled);
        const auto elapsed = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - prompt_start).count();
        const jint stats[] = { prompt_tokens, prefix,
            static_cast<jint>(std::min<int64_t>(elapsed, std::numeric_limits<jint>::max())) };
        e->SetIntArrayRegion(prompt_stats, 0, 3, stats);
        if (e->ExceptionCheck()) return static_cast<jint>(GenerationEnd::callback_stopped);

        auto *vocab = llama_model_get_vocab(s->model);
        using Sampler = std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)>;
        Sampler sampler(llama_sampler_chain_init(llama_sampler_chain_default_params()), llama_sampler_free);
        if (grammar) {
            const auto rules = str(e, grammar);
            auto *constraint = llama_sampler_init_grammar(vocab, rules.c_str(), "root");
            if (!constraint) throw std::runtime_error("Die Antwortregeln konnten nicht geladen werden.");
            llama_sampler_chain_add(sampler.get(), constraint);
        } else {
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, 1.12f, 0.10f, 0.0f));
        }
        if (temperature <= 0) {
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());
        } else {
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_k(40));
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_p(0.9f, 1));
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_temp(temperature));
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
        }

        jclass callback_class = e->GetObjectClass(callback);
        jmethodID method = e->GetMethodID(callback_class, "onBytes", "([B)Z");
        e->DeleteLocalRef(callback_class);
        if (!method) return static_cast<jint>(GenerationEnd::callback_stopped);

        std::vector<char> piece(256);
        for (int i = 0; i < limit && !cancelled; ++i) {
            auto token = llama_sampler_sample(sampler.get(), s->ctx, -1);
            if (llama_vocab_is_eog(vocab, token)) return static_cast<jint>(GenerationEnd::completed);

            int len = llama_token_to_piece(vocab, token, piece.data(), piece.size(), 0, false);
            if (len < 0) {
                piece.resize(-len);
                len = llama_token_to_piece(vocab, token, piece.data(), piece.size(), 0, false);
            }
            if (len > 0) {
                jbyteArray bytes = e->NewByteArray(len);
                if (!bytes) return static_cast<jint>(GenerationEnd::callback_stopped);
                e->SetByteArrayRegion(bytes, 0, len, reinterpret_cast<const jbyte *>(piece.data()));
                const bool keep = e->CallBooleanMethod(callback, method, bytes);
                e->DeleteLocalRef(bytes);
                if (cancelled) return static_cast<jint>(GenerationEnd::cancelled);
                if (e->ExceptionCheck() || !keep) return static_cast<jint>(GenerationEnd::callback_stopped);
            }
            if (cancelled) return static_cast<jint>(GenerationEnd::cancelled);
            // The final token does not have to be evaluated when no token follows it.
            if (i + 1 == limit) break;
            if (llama_decode(s->ctx, llama_batch_get_one(&token, 1)) != 0) {
                s->cached.clear();
                if (cancelled) return static_cast<jint>(GenerationEnd::cancelled);
                throw std::runtime_error("Tokenberechnung fehlgeschlagen");
            }
            s->cached.push_back(token);
        }
        return static_cast<jint>(cancelled ? GenerationEnd::cancelled : GenerationEnd::limit_reached);
    } catch (const std::exception &x) {
        if (s) s->cached.clear();
        error(e, x.what());
        return static_cast<jint>(GenerationEnd::callback_stopped);
    }
}
