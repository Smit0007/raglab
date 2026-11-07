import winreg, urllib.request, json, random, sys
from pathlib import Path

# Resolve API key
api_key = None
try:
    k = winreg.OpenKey(winreg.HKEY_CURRENT_USER, 'Environment')
    api_key, _ = winreg.QueryValueEx(k, 'GOOGLE_API_KEY')
    winreg.CloseKey(k)
except Exception as e:
    print('Failed to read registry:', e)

if not api_key:
    print('No API Key')
    sys.exit(1)

def count_tokens(prompt_text, system_instruction):
    url = f'https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:countTokens?key={api_key}'
    # Prepend system instruction as part of contents to obtain precise total token calculation
    full_text = f"{system_instruction}\n\n{prompt_text}"
    body = json.dumps({
        'contents': [{'parts': [{'text': full_text}]}]
    }).encode('utf-8')
    req = urllib.request.Request(url, data=body, headers={'Content-Type': 'application/json'})
    resp = urllib.request.urlopen(req)
    data = json.loads(resp.read().decode('utf-8'))
    return data.get('totalTokens')

sys.path.append('evaluation/harnesses')
from run_experiment_3_long_context_litm import build_distractor_corpus

fact_a = "Under the Project Chronos specification, cluster deployment codename 'Aero-7' is assigned security classification tier 'Omega-Blue'."
fact_b = "For cluster deployments with security classification tier 'Omega-Blue', the mandatory cryptographic key rotation interval is exactly 43 days."
target_question = "Under Project Chronos, what is the mandatory cryptographic key rotation interval for deployment codename 'Aero-7'?"
system_instruction = (
    "You are an exact factual research assistant. Synthesize the provided passages to answer the question. "
    "Provide only the precise number or time interval (e.g. '43 days'). If the question cannot be answered from the text, state 'INSUFFICIENT_EVIDENCE'."
)

all_distractors = build_distractor_corpus()

results = []
for N in [32, 64, 128]:
    D_count = N - 2
    for pos in [0.0, 0.25, 0.50, 0.75, 1.0]:
        rng = random.Random(1000 * N + 0) # trial 0 seed
        sampled_distractors = rng.sample(all_distractors, D_count)
        insert_idx = int(round(pos * D_count))
        insert_idx = max(0, min(insert_idx, D_count))
        ctx_list = list(sampled_distractors)
        ctx_list.insert(insert_idx, fact_b)
        ctx_list.insert(insert_idx, fact_a)
        
        prompt_lines = [f"Read the following {N} reference passages carefully. Find the relevant configuration facts and calculate the exact requested metric.\n"]
        for i, ctx in enumerate(ctx_list):
            prompt_lines.append(f"Passage [{i + 1}]:\n{ctx}\n")
        prompt_lines.append(f"Question: {target_question}\nAnswer with only the exact interval (e.g. '43 days'):\nAnswer:")
        prompt = "\n".join(prompt_lines)
        
        tokens = count_tokens(prompt, system_instruction)
        results.append((N, pos, tokens))
        print(f"N={N:3d}, pos={pos:.2f}, tokens={tokens}")

# Calculate max per-minute token consumption at 8.0s inter-request pacing (~9.8s total cycle)
cycle_sec = 9.8
calls_per_min = 60.0 / cycle_sec
max_tokens_single_call = max(r[2] for r in results)
peak_tpm = calls_per_min * max_tokens_single_call
print("---")
print(f"Calls per minute at 8.0s pause: {calls_per_min:.2f} RPM")
print(f"Max tokens in any single call: {max_tokens_single_call}")
print(f"Max TPM at peak context length: {peak_tpm:.2f} TPM")
