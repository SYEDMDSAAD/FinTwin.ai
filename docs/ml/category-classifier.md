# FinTwin's category classifier

A small model of FinTwin's own that sorts payees into categories. It sits in front of Gemini: payees it's confident about are answered locally, and only the rest are sent to the language model. Code: `ai-service/categories/train.py` (training), `ai-service/categories/classifier.py` (serving).

## Why have one

- **Privacy:** a payee the model knows never leaves FinTwin.
- **Speed and cost:** no Gemini call (and no 20-a-day free-tier limit) for the common payees.
- **It improves with use:** every category a user corrects becomes training data, but only from users who turned on "Help improve FinTwin's AI".

## How it works, step by step

`train.py` runs these steps in order.

1. **Load.** It reads the anonymised export: one JSON object per transaction. It keeps only:
   - categories the model may answer (the 12 in `categories/names.py`);
   - payments going out;
   - payees with some text left after cleaning.

   People, transfers to oneself and income are decided by rules, so the model never learns them.
2. **Label.** Not every label is equally trustworthy:
   - a category a person corrected or confirmed counts **3×**;
   - a brand rule counts 1×;
   - a guess from a shop word counts 0.5×;
   - a row FinTwin sorted on its own counts only once a person has reviewed it, so the model never learns from its own answers.

   That's `weight()`, the same idea as a weighted average. Duplicate payees per user count once, so a daily chai doesn't outvote everything.
3. **Split.** A quarter of the *users* are held out for testing. Their rows are never seen during training. This answers the real question, "does it work for someone new?". Splitting rows instead would let the model memorise a user's own payees and look better than it is.
4. **Fit.** A three-stage pipeline, like a chain of `Function`s in Java:
   - **`HashingVectorizer`** cuts the text into 2–4-letter pieces: `"swiggy"` → `" sw"`, `"swi"`, `"wig"`, `"igg"`, and so on. Each piece is hashed into one of 131,072 slots, like `hashCode() % n`. Letter pieces cope with banks' spellings ("SWIGGY LTD", "Swiggy Instamart") better than whole words. Hashing also means **the model stores no words at all**, so no payee text is inside the model file.
   - **`TfidfTransformer`** down-weights pieces that are everywhere ("ltd", "pvt"), so the distinctive ones matter more.
   - **`LogisticRegression`** learns one weight per slot per category and turns the sum into a probability for each category. It's a linear model: fast, small, and easy to reason about.
5. **Measure.** On the held-out users it computes:
   - accuracy (the top guess is right);
   - precision at each confidence level (of the answers given with ≥ X% confidence, the share that are right).
6. **Pick the threshold.** The lowest confidence at which **at least 97%** of answers are right, measured on at least 20 held-out answers. Below it the model stays quiet and Gemini is asked. If no level reaches 97%, the threshold is `None` and the model never acts alone.
7. **Save.** The pipeline is fitted again on *all* rows (the held-out users were only for measuring). It's saved with the threshold and the figures to `ai-service/categories/model/classifier.joblib`, plus a `.json` copy of the report.

## Running it

1. **Export** the labelled data. It needs an admin token, and only consented users are included:
   ```
   FINTWIN_ADMIN_TOKEN=... scripts/export-training-data.sh https://<api> training-export-$(date +%F)
   ```
2. **Train** (in `ai-service/`, with scikit-learn 1.9.0, the version the service pins):
   ```
   python -m categories.train --data ../training-export-2026-12-01/categories.jsonl
   ```
   It prints the report. The figures to read first:
   - `accuracy`: top guess right, on new users.
   - `threshold`: the confidence at which it may act alone, or `null` if it may not yet.
   - `surePrecision` and `sureShare`: how often it's right when it acts, and how many payees that covers.
   - `topMistakes`: which categories it confuses. These are good hints for better rules or more labels.

   To try it without real data: `python -m categories.train --synthetic` (made-up payees, saved separately as `synthetic.joblib`). On made-up data it scores near 100%, because every made-up user pays the same brands. Real data will be lower, and the threshold is what keeps that safe.
3. **Ship:** rebuild and deploy `fintwin-ai`.
   - Cloud Build uploads the model file with the code. `.gcloudignore` keeps it; `.gitignore` keeps it out of git.
   - Admin → AI Quality shows whether it's loaded, with its figures.
   - Each answer it gives is marked as sorted by FinTwin and stays reviewable, as the sorting agent's answers already are.

## Rules for the model file

- **Never commit it.** The repo is public, and the file is learned from real people's payments. Even with no words stored, it's derived from their data.
- **Never load one you didn't train.** `joblib` files can run code when loaded.
- **Retrain when the labels grow,** say every few hundred new corrections, and compare `accuracy` and `sureShare` with the last report before replacing it.

## Where to go next (learning)

- **Try other models** in `build_pipeline()`: `LinearSVC` (calibrated), `ComplementNB`, or word n-grams alongside the letter pieces. Keep a model only if the held-out figures improve.
- **Add features:** amount bucket, channel (UPI/card/NEFT) and day of week are in the export already. That needs a `ColumnTransformer`, and the sorting agent would have to send those fields too.
- **Then anomaly detection** on the anomaly feedback export, the next step on the learning roadmap.
