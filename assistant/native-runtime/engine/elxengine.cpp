// ELONEXT AI ULTRA persistent local inference engine (elxengine).
//
// Origin: adopted from elonext-tech/Javis- native/itllm.cpp (commit 484f79f, same author/organization),
// pinned to the same llama.cpp revision. ELONEXT additions: EMBED command and --embedding mode, used by
// the embedding engine so one runtime (llama.cpp) serves both generation and semantic memory.
//
// One process keeps one GGUF model loaded (memory mapped) and answers many requests over
// stdin/stdout. It replaces the previous runner that loaded the weights again for every question.
//
// Protocol (all control lines end with '\n'; payloads are raw bytes, never parsed as commands):
//   in : GEN <max_tokens> <prompt_bytes> <grammar_bytes> [<mark>,<mark>...]\n<prompt><grammar>
//        marks (optional, at most 8) are byte offsets where a stable part of the prompt ends, such as
//        the system block or the current user turn. Recurrent and hybrid models (Qwen3.5) cannot erase
//        part of their state, so the engine saves a checkpoint of that state at each mark and restores
//        the closest one when a later prompt diverges, instead of recomputing the whole prompt.
//   in : CANCEL\n            stops the current prefill or generation as soon as possible
//   in : THREADS <n> <nb>\n  changes the thread count (thermal or game pressure)
//   in : SPEC <n>\n         most tokens speculated per step for the next GEN requests, 0..-spec (0 = off);
//                            the app turns it on for prompts that carry text the answer may copy
//   in : RESET\n             drops the cached context (used when the conversation is erased)
//   in : PING\n              answers PONG
//   in : EMBED <bytes>\n<text> (only with --embedding) answers  E <dim> <v1> <v2> ...\n  (L2-normalized, pooled)
//   in : IMG <max_tokens> <prompt_bytes> <width> <height>\n<prompt><width*height*3 RGB bytes>
//        (only with --mmproj) answers like GEN. The prompt holds one media marker (<__media__>) where the
//        image goes. Pixels arrive already decoded and resized by the app (Android's own image decoder):
//        the engine never parses image files. The vision projector is loaded for the request and freed
//        right after it unless -mmproj-keep 1, so its memory is returned to Android between images.
//   in : QUIT\n              exits (closing stdin has the same effect)
//   out: READY <n_ctx> <n_threads> <rss_kb> <peak_kb>\n   once, after the model loaded
//   out: T <bytes>\n<bytes>                        one piece of the answer
//   out: END <reason> <prompt> <reused> <generated> <prefill_ms> <gen_ms> <reuse> <checkpoints> <ckpt_bytes> <rss_kb> <peak_kb>\n
//        followed, for GEN, by <drafted> <accepted>: draft tokens checked and kept by prompt-lookup speculation
//        (both 0 when -spec is off). Older readers ignore the extra fields.
//        reason = eos | length | cancel; reuse = keep (shared prefix) | ckpt (checkpoint restored) | none
//        rss_kb / peak_kb = VmRSS / VmHWM of this process (Linux /proc), so the app routes by measured memory
//   out: ERR <code>\n        code = ctx | tokenize | decode | grammar | request | vision (projector failed to load)
//   out: PONG\n
// The prompt is used only for this request. Nothing is written to disk and the prompt is never echoed.
// The text the model produces is returned as data; the engine never executes it.

#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <clocale>
#include <condition_variable>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace {

struct Request {
    int max_tokens = 0;
    std::string prompt;
    std::string grammar;
    std::vector<size_t> marks;
    bool reset = false;
    bool embed = false;
    bool image = false;
    int width = 0;
    int height = 0;
    std::string pixels;
    int threads = 0;
    int threads_batch = 0;
    int spec = -1;
};

std::mutex queue_mutex;
std::condition_variable queue_ready;
std::deque<Request> queue;
std::atomic<bool> cancel_flag{false};
std::atomic<bool> input_closed{false};
std::mutex out_mutex;

void emit_line(const std::string & line) {
    std::lock_guard<std::mutex> lock(out_mutex);
    fwrite(line.data(), 1, line.size(), stdout);
    fputc('\n', stdout);
    fflush(stdout);
}

void emit_piece(const char * data, size_t size) {
    std::lock_guard<std::mutex> lock(out_mutex);
    fprintf(stdout, "T %zu\n", size);
    fwrite(data, 1, size, stdout);
    fflush(stdout);
}

bool read_exact(std::string & dest, size_t size) {
    dest.resize(size);
    size_t done = 0;
    while (done < size) {
        size_t n = fread(&dest[done], 1, size - done, stdin);
        if (n == 0) return false;
        done += n;
    }
    return true;
}

bool read_line(std::string & line) {
    line.clear();
    int c;
    while ((c = fgetc(stdin)) != EOF) {
        if (c == '\n') return true;
        if (line.size() > 256) return false;  // control lines are short
        line.push_back(static_cast<char>(c));
    }
    return false;
}

void push(Request r) {
    {
        std::lock_guard<std::mutex> lock(queue_mutex);
        queue.push_back(std::move(r));
    }
    queue_ready.notify_one();
}

// Optional " m1,m2,..." after the GEN sizes: increasing offsets inside the prompt, at most 8.
bool parse_marks(const char * rest, size_t prompt_bytes, std::vector<size_t> & marks) {
    while (*rest == ' ') rest++;
    if (*rest == '\0') return true;
    while (true) {
        char * end = nullptr;
        unsigned long long v = strtoull(rest, &end, 10);
        if (end == rest || v == 0 || v >= prompt_bytes || marks.size() >= 8) return false;
        if (!marks.empty() && v <= marks.back()) return false;
        marks.push_back((size_t) v);
        if (*end == '\0') return true;
        if (*end != ',') return false;
        rest = end + 1;
    }
}

// Reads commands while the main thread works, so CANCEL arrives during generation.
void reader() {
    std::string line;
    const size_t limit = 1u << 22;  // 4 MiB per prompt or grammar
    while (read_line(line)) {
        if (line == "CANCEL") {
            cancel_flag = true;
        } else if (line == "PING") {
            emit_line("PONG");
        } else if (line == "QUIT") {
            break;
        } else if (line == "RESET") {
            cancel_flag = true;
            Request r;
            r.reset = true;
            push(std::move(r));
        } else if (line.rfind("THREADS ", 0) == 0) {
            Request r;
            if (sscanf(line.c_str() + 8, "%d %d", &r.threads, &r.threads_batch) != 2 ||
                r.threads < 1 || r.threads > 16 || r.threads_batch < 1 || r.threads_batch > 16) {
                emit_line("ERR request");
                continue;
            }
            push(std::move(r));
        } else if (line.rfind("SPEC ", 0) == 0) {
            Request r;
            if (sscanf(line.c_str() + 5, "%d", &r.spec) != 1 || r.spec < 0 || r.spec > 16) {
                emit_line("ERR request");
                continue;
            }
            push(std::move(r));
        } else if (line.rfind("EMBED ", 0) == 0) {
            Request r;
            long long text_bytes = -1;
            if (sscanf(line.c_str() + 6, "%lld", &text_bytes) != 1 || text_bytes < 1 || (size_t) text_bytes > limit) {
                emit_line("ERR request");
                break;
            }
            if (!read_exact(r.prompt, (size_t) text_bytes)) break;
            r.embed = true;
            cancel_flag = false;
            push(std::move(r));
        } else if (line.rfind("IMG ", 0) == 0) {
            Request r;
            long long prompt_bytes = -1;
            bool valid = sscanf(line.c_str() + 4, "%d %lld %d %d", &r.max_tokens, &prompt_bytes, &r.width, &r.height) == 4 &&
                r.max_tokens >= 1 && r.max_tokens <= 8192 && prompt_bytes >= 1 && (size_t) prompt_bytes <= limit &&
                r.width >= 16 && r.height >= 16 && r.width <= 4096 && r.height <= 4096;
            if (!valid) {
                emit_line("ERR request");
                break;
            }
            if (!read_exact(r.prompt, (size_t) prompt_bytes) || !read_exact(r.pixels, (size_t) r.width * r.height * 3)) break;
            r.image = true;
            cancel_flag = false;
            push(std::move(r));
        } else if (line.rfind("GEN ", 0) == 0) {
            Request r;
            long long prompt_bytes = -1, grammar_bytes = -1;
            int used = 0;
            bool valid = sscanf(line.c_str() + 4, "%d %lld %lld%n", &r.max_tokens, &prompt_bytes, &grammar_bytes, &used) == 3 &&
                r.max_tokens >= 1 && r.max_tokens <= 8192 && prompt_bytes >= 1 && grammar_bytes >= 0 &&
                (size_t) prompt_bytes <= limit && (size_t) grammar_bytes <= limit;
            if (valid) valid = parse_marks(line.c_str() + 4 + used, (size_t) prompt_bytes, r.marks);
            if (!valid) {
                emit_line("ERR request");
                break;  // the stream position is unknown: stop instead of reading payload as commands
            }
            if (!read_exact(r.prompt, (size_t) prompt_bytes) || !read_exact(r.grammar, (size_t) grammar_bytes)) break;
            cancel_flag = false;
            push(std::move(r));
        } else {
            emit_line("ERR request");
        }
    }
    input_closed = true;
    cancel_flag = true;
    queue_ready.notify_one();
}

bool abort_requested(void *) { return cancel_flag.load(); }

// Resident memory of this process in kB from /proc/self/status: VmRSS (now) and VmHWM (peak). 0 if unknown.
std::string memory_kb() {
    long long rss = 0, peak = 0;
    if (FILE * f = fopen("/proc/self/status", "r")) {
        char line[256];
        while (fgets(line, sizeof(line), f)) {
            if (strncmp(line, "VmRSS:", 6) == 0) rss = atoll(line + 6);
            else if (strncmp(line, "VmHWM:", 6) == 0) peak = atoll(line + 6);
        }
        fclose(f);
    }
    return std::to_string(rss) + " " + std::to_string(peak);
}

long long now_ms() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now().time_since_epoch()).count();
}

int arg_int(int argc, char ** argv, const char * name, int fallback) {
    for (int i = 1; i + 1 < argc; i++) if (strcmp(argv[i], name) == 0) return atoi(argv[i + 1]);
    return fallback;
}

float arg_float(int argc, char ** argv, const char * name, float fallback) {
    for (int i = 1; i + 1 < argc; i++) if (strcmp(argv[i], name) == 0) return (float) atof(argv[i + 1]);
    return fallback;
}

const char * arg_str(int argc, char ** argv, const char * name) {
    for (int i = 1; i + 1 < argc; i++) if (strcmp(argv[i], name) == 0) return argv[i + 1];
    return nullptr;
}

}  // namespace

int main(int argc, char ** argv) {
    std::setlocale(LC_NUMERIC, "C");
    const char * model_path = arg_str(argc, argv, "-m");
    if (model_path == nullptr) {
        fprintf(stderr, "usage: %s -m model.gguf [-c ctx] [-t threads] [-tb threads_batch] [-b batch] [-temp t] [-seed s] [-ckpt n] [-spec n] [-spec-ngram n] [-spec-rs 0|1]\n", argv[0]);
        return 2;
    }
    const int n_ctx = arg_int(argc, argv, "-c", 4096);
    const int n_threads = arg_int(argc, argv, "-t", 4);
    const int n_threads_batch = arg_int(argc, argv, "-tb", n_threads);
    const int n_batch = arg_int(argc, argv, "-b", 256);
    const float temp = arg_float(argc, argv, "-temp", 0.7f);
    const int seed = arg_int(argc, argv, "-seed", 1234);
    const int ngl = arg_int(argc, argv, "-ngl", 0);
    // Checkpoints kept for recurrent and hybrid models (0 disables them). Each one holds the recurrent
    // state only, a few to tens of MiB depending on the model.
    const size_t max_checkpoints = (size_t) std::max(0, arg_int(argc, argv, "-ckpt", 3));
    // Test switch: treat any model as unable to erase part of its state and checkpoint the whole
    // sequence state, so the checkpoint path can be tested with a small attention-only model.
    const bool ckpt_test = arg_int(argc, argv, "-ckpt-test", 0) != 0;
    // Prompt-lookup speculation (no second model): after each sampled token, the engine looks for the last
    // n tokens earlier in the context (prompt or answer) and proposes the tokens that followed them there.
    // One forward pass checks the whole proposal; the sampler keeps the prefix it would have produced anyway
    // and the rest is rolled back. -spec = most tokens proposed per step (0 = off, the original loop);
    // -spec-ngram = shortest match accepted (tried from 4 down to it). -spec-rs 1 rolls a hybrid model back
    // with recurrent-state snapshots kept by llama.cpp; 0 saves one checkpoint before each checked proposal.
    const int spec_max = std::max(0, std::min(16, arg_int(argc, argv, "-spec", 0)));
    const int spec_ngram = std::max(1, std::min(4, arg_int(argc, argv, "-spec-ngram", 3)));
    const bool spec_rs = arg_int(argc, argv, "-spec-rs", 1) != 0;
    int spec_now = spec_max;  // lowered per request with SPEC
    // Embedding mode: the context pools token states into one vector per request (EMBED only).
    bool embedding_mode = false;
    for (int i = 1; i < argc; i++) if (strcmp(argv[i], "--embedding") == 0) embedding_mode = true;
    // Vision: projector file (loaded only for IMG requests), whether to keep it loaded between images,
    // and the most image tokens one picture may take (bounds encoder time and context use on a phone).
    const char * mmproj_path = arg_str(argc, argv, "--mmproj");
    const bool keep_vision = arg_int(argc, argv, "-mmproj-keep", 0) != 0;
    const int image_max_tokens = arg_int(argc, argv, "-imgtok", 256);

    llama_backend_init();
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = ngl;
    mp.load_mode = LLAMA_LOAD_MODE_MMAP;  // weights stay in the page cache, the kernel can drop them under pressure
    llama_model * model = llama_model_load_from_file(model_path, mp);
    if (model == nullptr) {
        fprintf(stderr, "elxengine: model load failed\n");
        return 3;
    }
    const llama_vocab * vocab = llama_model_get_vocab(model);

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = n_ctx;
    cp.n_batch = n_batch;
    cp.n_ubatch = n_batch;
    cp.n_threads = n_threads;
    cp.n_threads_batch = n_threads_batch;
    cp.n_seq_max = 1;
    cp.no_perf = true;
    const bool hybrid = llama_model_is_recurrent(model) || llama_model_is_hybrid(model);
    if (spec_max > 0 && spec_rs && hybrid && !embedding_mode) cp.n_rs_seq = (uint32_t) spec_max;
    if (embedding_mode) {
        cp.embeddings = true;
        cp.n_ubatch = cp.n_batch = std::max(n_batch, std::min(n_ctx, 2048));  // a whole text in one ubatch (non-causal models)
    }
    llama_context * ctx = llama_init_from_model(model, cp);
    if (ctx == nullptr) {
        fprintf(stderr, "elxengine: context creation failed\n");
        llama_model_free(model);
        return 4;
    }
    llama_set_abort_callback(ctx, abort_requested, nullptr);
    llama_memory_t memory = llama_get_memory(ctx);
    llama_batch_ext * batch = llama_batch_ext_init(ctx);
    const int ctx_size = (int) llama_n_ctx(ctx);
    const bool partial_rm = !ckpt_test && !hybrid;
    // Rollback of a rejected proposal: attention-only models remove the tail; hybrid ones need the snapshots.
    const bool spec_seq_rm = partial_rm || (spec_max > 0 && llama_n_rs_seq(ctx) >= (uint32_t) spec_max);
    const llama_state_seq_flags ckpt_flags = ckpt_test ? 0 : LLAMA_STATE_SEQ_FLAGS_PARTIAL_ONLY;

    std::thread input(reader);
    emit_line("READY " + std::to_string(ctx_size) + " " + std::to_string(n_threads) + " " + memory_kb());

    mtmd_context * vision = nullptr;
    auto release_vision = [&]() {
        if (vision != nullptr && !keep_vision) { mtmd_free(vision); vision = nullptr; }
    };
    auto make_sampler = [&](const std::string & grammar) -> llama_sampler * {
        llama_sampler * sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
        if (!grammar.empty()) {
            llama_sampler * g = llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
            if (g == nullptr) {
                llama_sampler_free(sampler);
                return nullptr;
            }
            llama_sampler_chain_add(sampler, g);
        }
        if (temp <= 0.0f) {
            llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
        } else {
            llama_sampler_chain_add(sampler, llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, 1.05f, 0.0f, 0.0f));
            llama_sampler_chain_add(sampler, llama_sampler_init_top_k(20));
            llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.8f, 1));
            llama_sampler_chain_add(sampler, llama_sampler_init_temp(temp));
            llama_sampler_chain_add(sampler, llama_sampler_init_dist((uint32_t) seed));
        }
        return sampler;
    };

    std::vector<llama_token> cached;  // tokens whose state is in memory, in order
    std::vector<llama_token> tokens;
    std::vector<llama_token> prefix;
    std::vector<llama_token> draft;
    std::vector<uint8_t> spec_ckpt;  // state before a checked proposal (hybrid model without snapshots)
    char piece[256];

    // Saved states, in increasing n_tokens. Each one is the state after cached[0, n_tokens).
    // Invariant: every checkpoint covers a prefix of `cached`; anything that changes the cache below
    // a checkpoint removes it, and clearing the memory removes all of them.
    struct Checkpoint {
        size_t n_tokens;
        std::vector<uint8_t> data;
    };
    std::vector<Checkpoint> checkpoints;
    auto checkpoint_bytes = [&]() {
        size_t total = 0;
        for (const auto & c : checkpoints) total += c.data.size();
        return total;
    };
    auto forget_all = [&]() {
        llama_memory_clear(memory, true);
        cached.clear();
        checkpoints.clear();
    };
    auto save_checkpoint = [&](size_t n_tokens) {
        const size_t size = llama_state_seq_get_size_ext(ctx, 0, ckpt_flags);
        if (size == 0) return;
        Checkpoint c;
        c.n_tokens = n_tokens;
        c.data.resize(size);
        if (llama_state_seq_get_data_ext(ctx, c.data.data(), size, 0, ckpt_flags) != size) return;
        while (!checkpoints.empty() && checkpoints.back().n_tokens >= n_tokens) checkpoints.pop_back();
        checkpoints.push_back(std::move(c));
        // Keep the first one (system block, reused after the history is trimmed) and the newest ones.
        while (checkpoints.size() > max_checkpoints) {
            checkpoints.erase(checkpoints.begin() + (max_checkpoints > 1 ? 1 : 0));
        }
        fprintf(stderr, "elxengine: checkpoint at %zu tokens, %.1f MiB, %zu kept\n", n_tokens,
                size / 1048576.0, checkpoints.size());
    };

    while (true) {
        Request r;
        {
            std::unique_lock<std::mutex> lock(queue_mutex);
            queue_ready.wait(lock, [] { return !queue.empty() || input_closed.load(); });
            if (queue.empty()) break;
            r = std::move(queue.front());
            queue.pop_front();
        }
        if (r.reset) {
            forget_all();
            continue;
        }
        if (r.spec >= 0) {
            spec_now = std::min(r.spec, spec_max);
            continue;
        }
        if (r.threads > 0) {
            llama_set_n_threads(ctx, r.threads, r.threads_batch);
            continue;
        }
        if (r.embed != embedding_mode) { emit_line("ERR request"); continue; }
        if (r.embed) {
            int ne = -llama_tokenize(vocab, r.prompt.data(), (int32_t) r.prompt.size(), nullptr, 0, true, true);
            if (ne <= 0) { emit_line("ERR tokenize"); continue; }
            tokens.resize(ne);
            if (llama_tokenize(vocab, r.prompt.data(), (int32_t) r.prompt.size(), tokens.data(), ne, true, true) < 0) {
                emit_line("ERR tokenize"); continue;
            }
            if (ne > (int) llama_n_batch(ctx)) tokens.resize(llama_n_batch(ctx));  // truncate long texts
            forget_all();
            llama_batch_ext_clear(batch);
            bool bad = false;
            for (size_t i = 0; i < tokens.size(); i++) {
                int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
                llama_pos pos = (llama_pos) i;
                if (idx < 0 || !llama_batch_ext_set_pos(batch, idx, &pos) || !llama_batch_ext_set_output_embd(batch, idx, true)) { bad = true; break; }
            }
            if (bad || llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) { forget_all(); emit_line("ERR decode"); continue; }
            const float * e = llama_get_embeddings_seq(ctx, 0);
            if (e == nullptr) { forget_all(); emit_line("ERR pooling"); continue; }
            const int dim = llama_model_n_embd(model);
            double norm = 0;
            for (int i = 0; i < dim; i++) norm += (double) e[i] * e[i];
            norm = norm > 0 ? 1.0 / std::sqrt(norm) : 0.0;
            std::string out = "E " + std::to_string(dim);
            char num[32];
            for (int i = 0; i < dim; i++) { snprintf(num, sizeof(num), " %.6g", e[i] * norm); out += num; }
            forget_all();
            emit_line(out);
            continue;
        }

        if (r.image) {
            // One picture per request; the conversation cache is not reused across it.
            if (mmproj_path == nullptr) { emit_line("ERR request"); continue; }
            forget_all();
            long long t0 = now_ms();
            if (vision == nullptr) {
                mtmd_context_params mpar = mtmd_context_params_default();
                mpar.use_gpu = false;
                mpar.print_timings = false;
                mpar.n_threads = n_threads;
                mpar.warmup = false;
                if (image_max_tokens > 0) mpar.image_max_tokens = image_max_tokens;
                vision = mtmd_init_from_file(mmproj_path, model, mpar);
                if (vision != nullptr && !mtmd_support_vision(vision)) { mtmd_free(vision); vision = nullptr; }
                if (vision == nullptr) { emit_line("ERR vision"); continue; }
            }
            mtmd_bitmap * bmp = mtmd_bitmap_init((uint32_t) r.width, (uint32_t) r.height, (const unsigned char *) r.pixels.data());
            mtmd_input_chunks * chunks = mtmd_input_chunks_init();
            mtmd_input_text text{};
            text.text = r.prompt.c_str();
            text.text_len = r.prompt.size();
            text.add_special = true;
            text.parse_special = true;
            const mtmd_bitmap * bitmaps[1] = {bmp};
            int32_t tk = (bmp != nullptr && chunks != nullptr) ? mtmd_tokenize(vision, chunks, &text, bitmaps, 1) : 2;
            // Image tokens count as KV entries; with M-RoPE their positions advance less than their count.
            const int n_prompt = tk == 0 ? (int) mtmd_helper_get_n_tokens(chunks) : 0;
            const bool fits = n_prompt < ctx_size - 8;
            llama_pos n_past = 0;
            int32_t ev = (tk == 0 && fits) ? mtmd_helper_eval_chunks(vision, ctx, chunks, 0, 0, n_batch, true, &n_past) : -1;
            if (chunks != nullptr) mtmd_input_chunks_free(chunks);
            if (bmp != nullptr) mtmd_bitmap_free(bmp);
            std::string().swap(r.pixels);
            long long t1 = now_ms();
            if (tk != 0 || !fits || ev != 0) {
                forget_all();
                release_vision();
                if (cancel_flag && tk == 0 && fits) {
                    emit_line("END cancel " + std::to_string(n_prompt) + " 0 0 " + std::to_string(t1 - t0) + " 0 none 0 0 " + memory_kb());
                } else {
                    emit_line(tk != 0 ? "ERR tokenize" : !fits ? "ERR ctx" : "ERR decode");
                }
                continue;
            }
            llama_sampler * sampler = make_sampler("");
            int generated = 0;
            const char * reason = "length";
            const int max_tokens = std::min(r.max_tokens, ctx_size - n_prompt);
            while (generated < max_tokens) {
                if (cancel_flag) { reason = "cancel"; break; }
                llama_token id = llama_sampler_sample(sampler, ctx, -1);
                if (llama_vocab_is_eog(vocab, id)) { reason = "eos"; break; }
                int len = llama_token_to_piece(vocab, id, piece, sizeof(piece), 0, false);
                if (len < 0) { reason = "eos"; break; }
                emit_piece(piece, (size_t) len);
                generated++;
                if (n_prompt + generated >= ctx_size) { reason = "length"; break; }
                llama_batch_ext_clear(batch);
                int32_t idx = llama_batch_ext_add_token(batch, 0, id);
                llama_pos pos = n_past;
                llama_batch_ext_set_pos(batch, idx, &pos);
                llama_batch_ext_set_output_logits(batch, idx, true);
                if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
                    reason = cancel_flag ? "cancel" : "length";
                    break;
                }
                n_past++;
            }
            long long t2 = now_ms();
            llama_sampler_free(sampler);
            std::string mem = memory_kb();
            forget_all();
            release_vision();
            emit_line(std::string("END ") + reason + " " + std::to_string(n_prompt) + " 0 " + std::to_string(generated) + " " +
                      std::to_string(t1 - t0) + " " + std::to_string(t2 - t1) + " none 0 0 " + mem);
            continue;
        }

        int n = -llama_tokenize(vocab, r.prompt.data(), (int32_t) r.prompt.size(), nullptr, 0, true, true);
        if (n <= 0) { emit_line("ERR tokenize"); continue; }
        tokens.resize(n);
        if (llama_tokenize(vocab, r.prompt.data(), (int32_t) r.prompt.size(), tokens.data(), n, true, true) < 0) {
            emit_line("ERR tokenize");
            continue;
        }
        if (n > ctx_size - 8) { emit_line("ERR ctx"); continue; }
        int max_tokens = std::min(r.max_tokens, ctx_size - n);

        // Token positions of the marks. A mark is used only if the prompt up to it tokenizes to a
        // prefix of the whole prompt (true at ChatML block boundaries).
        std::vector<size_t> ckpt_at;
        if (!partial_rm && max_checkpoints > 0) {
            for (size_t m : r.marks) {
                int k = -llama_tokenize(vocab, r.prompt.data(), (int32_t) m, nullptr, 0, true, true);
                if (k <= 0 || k >= n) continue;
                prefix.resize(k);
                if (llama_tokenize(vocab, r.prompt.data(), (int32_t) m, prefix.data(), k, true, true) != k) continue;
                if (!std::equal(prefix.begin(), prefix.end(), tokens.begin())) continue;
                if (ckpt_at.empty() || (size_t) k > ckpt_at.back()) ckpt_at.push_back((size_t) k);
            }
        }

        llama_sampler * sampler = make_sampler(r.grammar);
        if (sampler == nullptr) {
            emit_line("ERR grammar");
            continue;
        }

        // Prefix reuse: keep the cached state for the longest common prefix, recompute the rest.
        size_t common = 0;
        while (common < cached.size() && common < tokens.size() && cached[common] == tokens[common]) common++;
        if (common == tokens.size()) common--;  // the last prompt token must be decoded to obtain logits
        // Checkpoints past the shared prefix describe the previous conversation.
        while (!checkpoints.empty() && checkpoints.back().n_tokens > common) checkpoints.pop_back();
        const char * reuse = "keep";
        if (common < cached.size()) {
            if (!(partial_rm && llama_memory_seq_rm(memory, 0, (llama_pos) common, -1))) {
                // Recurrent state cannot move back: restore the closest checkpoint, then drop the
                // attention entries after it. Without a usable checkpoint, recompute everything.
                bool restored = false;
                if (!checkpoints.empty()) {
                    const Checkpoint & c = checkpoints.back();
                    restored = llama_state_seq_set_data_ext(ctx, c.data.data(), c.data.size(), 0, ckpt_flags) == c.data.size() &&
                               llama_memory_seq_rm(memory, 0, (llama_pos) c.n_tokens, -1);
                    if (restored) common = c.n_tokens;
                }
                if (restored) {
                    reuse = "ckpt";
                } else {
                    forget_all();
                    common = 0;
                }
            }
            cached.resize(common);
        }
        if (common == 0) reuse = "none";
        const size_t reused = common;
        size_t next_ckpt = 0;
        while (next_ckpt < ckpt_at.size() && ckpt_at[next_ckpt] <= common) next_ckpt++;

        long long t0 = now_ms();
        bool failed = false;
        for (size_t start = common; start < tokens.size() && !failed;) {
            size_t end = std::min(tokens.size(), start + (size_t) n_batch);
            if (next_ckpt < ckpt_at.size() && ckpt_at[next_ckpt] < end) end = ckpt_at[next_ckpt];
            llama_batch_ext_clear(batch);
            for (size_t i = start; i < end; i++) {
                int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
                llama_pos pos = (llama_pos) i;
                if (idx < 0 || !llama_batch_ext_set_pos(batch, idx, &pos)) { failed = true; break; }
            }
            if (failed) break;
            llama_batch_ext_set_output_logits(batch, (int32_t) (end - start - 1), end == tokens.size());
            int rc = llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
            if (rc != 0) { failed = true; break; }
            cached.insert(cached.end(), tokens.begin() + start, tokens.begin() + end);
            if (next_ckpt < ckpt_at.size() && ckpt_at[next_ckpt] == end) {
                save_checkpoint(end);
                next_ckpt++;
            }
            start = end;
        }
        long long t1 = now_ms();
        if (failed) {
            // State after an aborted or failed batch is unknown: drop it.
            forget_all();
            llama_sampler_free(sampler);
            if (cancel_flag) {
                emit_line("END cancel " + std::to_string(n) + " " + std::to_string(reused) + " 0 " +
                          std::to_string(t1 - t0) + " 0 " + reuse + " 0 0 " + memory_kb());
            } else {
                emit_line("ERR decode");
            }
            continue;
        }

        int generated = 0;
        int drafted = 0, accepted = 0;
        // Adaptive proposal size: doubles while proposals are kept whole, shrinks to what was kept, and after
        // a proposal whose first token was refused the next lookups are skipped (1, 2, 4 ... 32 tokens), so a
        // text that does not repeat its context pays almost nothing for the speculation.
        int want = spec_now > 0 ? std::max(1, spec_now / 2) : 0, skip = 0, backoff = 0;
        const char * reason = "length";
        llama_token id = llama_sampler_sample(sampler, ctx, -1);
        while (generated < max_tokens) {
            if (cancel_flag) { reason = "cancel"; break; }
            if (llama_vocab_is_eog(vocab, id)) { reason = "eos"; break; }
            int len = llama_token_to_piece(vocab, id, piece, sizeof(piece), 0, false);
            if (len < 0) { reason = "eos"; break; }
            emit_piece(piece, (size_t) len);
            generated++;
            if ((int) cached.size() >= ctx_size) { reason = "length"; break; }
            // Proposal: the tokens that followed the latest earlier occurrence of the last n tokens.
            draft.clear();
            const int room = std::min(want, std::min(max_tokens - generated, ctx_size - 1 - (int) cached.size()));
            if (skip > 0) skip--;
            else if (room > 0) {
                const size_t len_h = cached.size() + 1;  // the context so far followed by id
                auto at = [&](size_t i) { return i < cached.size() ? cached[i] : id; };
                for (int ng = 4; ng >= spec_ngram && draft.empty(); ng--) {
                    if (len_h <= (size_t) ng + 1) continue;
                    for (size_t j = len_h - (size_t) ng; j-- > 0;) {
                        bool match = true;
                        for (int k = 0; k < ng && match; k++) match = at(j + (size_t) k) == at(len_h - (size_t) ng + (size_t) k);
                        if (!match) continue;
                        for (size_t k = j + (size_t) ng; k < len_h && (int) draft.size() < room; k++) draft.push_back(at(k));
                        break;
                    }
                }
            }
            const llama_pos base = (llama_pos) cached.size();
            if (!draft.empty() && !spec_seq_rm) {
                const size_t size = llama_state_seq_get_size_ext(ctx, 0, LLAMA_STATE_SEQ_FLAGS_PARTIAL_ONLY);
                spec_ckpt.resize(size);
                if (size == 0 || llama_state_seq_get_data_ext(ctx, spec_ckpt.data(), size, 0, LLAMA_STATE_SEQ_FLAGS_PARTIAL_ONLY) != size) draft.clear();
            }
            llama_batch_ext_clear(batch);
            bool bad = false;
            for (size_t i = 0; i <= draft.size() && !bad; i++) {
                int32_t idx = llama_batch_ext_add_token(batch, 0, i == 0 ? id : draft[i - 1]);
                llama_pos pos = base + (llama_pos) i;
                bad = idx < 0 || !llama_batch_ext_set_pos(batch, idx, &pos) || !llama_batch_ext_set_output_logits(batch, idx, true);
            }
            if (bad || llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
                forget_all();
                reason = cancel_flag ? "cancel" : "length";
                break;
            }
            cached.push_back(id);
            if (draft.empty()) {
                if (generated < max_tokens) id = llama_sampler_sample(sampler, ctx, -1);
                continue;
            }
            // Verify: sample at each position; a proposed token stays only if the sampler picks it there.
            // The token sampled at the first mismatch (or after a fully kept proposal) is the next one.
            size_t kept = 0;
            llama_token next = id;
            for (size_t i = 0; i <= draft.size(); i++) {
                next = llama_sampler_sample(sampler, ctx, (int32_t) i);
                if (i == draft.size() || next != draft[i] || llama_vocab_is_eog(vocab, next) || generated >= max_tokens || cancel_flag) break;
                len = llama_token_to_piece(vocab, next, piece, sizeof(piece), 0, false);
                if (len < 0) break;
                emit_piece(piece, (size_t) len);
                generated++;
                cached.push_back(next);
                kept++;
            }
            drafted += (int) draft.size();
            accepted += (int) kept;
            if (kept == draft.size()) want = std::min(spec_now, want * 2);
            else want = std::max(1, (int) kept + 1);
            if (kept == 0) { backoff = std::min(32, backoff == 0 ? 1 : backoff * 2); skip = backoff; }
            else backoff = 0;
            id = next;
            if (kept < draft.size()) {
                const llama_pos keep_to = base + 1 + (llama_pos) kept;
                bool ok;
                if (spec_seq_rm) {
                    ok = llama_memory_seq_rm(memory, 0, keep_to, -1);
                } else {
                    // Restore the state before the proposal and decode again only what was kept.
                    ok = llama_state_seq_set_data_ext(ctx, spec_ckpt.data(), spec_ckpt.size(), 0, LLAMA_STATE_SEQ_FLAGS_PARTIAL_ONLY) == spec_ckpt.size() &&
                         llama_memory_seq_rm(memory, 0, base, -1);
                    if (ok) {
                        llama_batch_ext_clear(batch);
                        for (llama_pos p = base; p < keep_to && ok; p++) {
                            int32_t idx = llama_batch_ext_add_token(batch, 0, cached[(size_t) p]);
                            ok = idx >= 0 && llama_batch_ext_set_pos(batch, idx, &p) &&
                                 llama_batch_ext_set_output_logits(batch, idx, p + 1 == keep_to);
                        }
                        ok = ok && llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) == 0;
                    }
                }
                if (!ok) {
                    forget_all();
                    reason = cancel_flag ? "cancel" : "length";
                    break;
                }
            }
        }
        long long t2 = now_ms();
        llama_sampler_free(sampler);
        emit_line(std::string("END ") + reason + " " + std::to_string(n) + " " + std::to_string(reused) + " " +
                  std::to_string(generated) + " " + std::to_string(t1 - t0) + " " + std::to_string(t2 - t1) + " " +
                  reuse + " " + std::to_string(checkpoints.size()) + " " + std::to_string(checkpoint_bytes()) + " " +
                  memory_kb() + " " + std::to_string(drafted) + " " + std::to_string(accepted));
    }

    if (input.joinable()) input.detach();  // stdin may still be open after QUIT
    if (vision != nullptr) mtmd_free(vision);
    llama_batch_ext_free(batch);
    llama_free(ctx);
    llama_model_free(model);
    llama_backend_free();
    return 0;
}
