# ClickPro Managed Gemini Proxy (Zero-Key AI + $100 Hard Spend Cap)

This proxy lets **every ClickPro user** tap **✦ AI** with **no API key** while keeping your Gemini API key strictly on Google Cloud (never inside the APK or website JS).

## Triple-Layer $100 Spend Protection
1. **Hard server-side cap (`MAX_SPEND_USD=95`):** Tracks exact `usageMetadata` token counts on every response (`gemini-helium`: `$1.50/1M` input, `$7.50/1M` output ≈ `$0.0038/edit`, so `$100` covers ~26,000 AI photo edits). At `$95`, the proxy stops calling Gemini immediately and returns `HTTP 429`.
2. **Abuse guards:** Fixed `gemini-helium` model, `180 KB` max body, JPEG image required, per-IP limits (`12/min`, `120/day`), and strict CORS (`https://abhayprakash.github.io` + native Android).
3. **Native Google Cloud Billing Spend Cap ($100/mo):**
   - Go to **Cloud Billing → Budgets & alerts → Create budget**.
   - Select **Spend cap enforcement** (GA since Oct 2026).
   - Scope to your single project and select **Gemini API** (`services/AEFD-7695-64FA`).
   - Set Target Amount to **`$100`** — Google automatically pauses the Gemini API if gross monthly spend hits `$100`.

## Deploy to Cloud Run
```bash
gcloud run deploy clickpro-ai-proxy \
  --source ./server \
  --region us-east1 \
  --allow-unauthenticated \
  --max-instances 1 \
  --set-env-vars MAX_SPEND_USD=95,ALLOWED_ORIGINS=https://abhayprakash.github.io \
  --set-secrets GEMINI_API_KEY=clickpro-gemini-api-key:latest
```
*(Create `clickpro-gemini-api-key` in Secret Manager once — never commit the key to Git.)*
