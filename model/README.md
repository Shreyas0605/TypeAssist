# Language model

`en.lm` (8.3 MB) holds 58,000 words, 392,000 word pairs, 597,000 triples and 252,000 four-word sequences with their probabilities.

## Accuracy

Measured on text that was held out of training:

| Test | Result |
|---|---|
| Next word in the first 3 suggestions, chat | 41% |
| Next word in the first 3 suggestions, articles and reviews | 25% |
| Next word in the first 3 suggestions, text messages | 18% |
| Key presses saved by using suggestions | 53% |
| Simulated typos fixed automatically | 87% |
| Simulated typos changed to the wrong word | 2.5% |
| Correct words wrongly changed | 0.01% |
| Swiped words right first time (simulated finger paths) | 91% |

The chat figure is flattering, because the test chats come from the same collections as the training chats.

## Sources

| Source | Used for | Licence |
|---|---|---|
| Topical-Chat (Amazon) | conversations | CDLA-Sharing 1.0 |
| Taskmaster 1 to 3 (Google) | conversations | CC BY 4.0 |
| MultiWOZ | conversations | MIT |
| NUS SMS Corpus (Chen and Kan, 2013) | text messages | free to use, asks to be cited |
| Movie reviews (Pang and Lee), via NLTK | articles | CC BY 4.0 |
| Switchboard sample, via NLTK | speech | Open Content License |
| MASC, via NLTK | mixed writing | open |
| wordfreq | word frequencies | Apache 2.0, data CC BY-SA 4.0 |
| SymSpell bigrams (Google Books and web counts) | word pairs | MIT |
| WordNet, NLTK names | capital letters | WordNet licence, free |
| codespell, better-profanity | words left out of the model | GPL 2.0 (list used only as a filter), MIT |

Emoji come from unicode-emoji-json (MIT, Unicode data).

## Retraining

1. Clone the datasets above into one folder and set `CORPUS` to it.
2. `pip install wordfreq symspellpy codespell better-profanity numpy`
3. `python train/1_corpus.py`, then `python train/2_prepare.py`
4. Build [KenLM](https://github.com/kpu/kenlm) and run `lmplz -o 4 --prune 0 1 1 2 --limit_vocab_file vocab.txt < train.txt > lm.arpa`
5. `python train/3_pack.py 0.2`, then copy `en.lm` to `android/app/src/main/assets`, and to `ios/Shared` as `en.bin`
