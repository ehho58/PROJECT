# STEP 1：PC にローカルAIを構築する（音声会話＋スマホカメラで画像認識）

インターネットにつながず、ゲーミングPCだけでAIを動かします。スマホはロボットの「頭」（カメラ・マイク・スピーカー）の代わりです。
あとでロボット本体を作るときは、スマホの役をラズパイに置き換えます。

```
 スマホ（ブラウザ）                         ゲーミングPC
 ┌────────────┐   同じ Wi-Fi / HTTPS   ┌──────────────────────────────────┐
 │ カメラ      │ ──── 画像(JPEG) ────▶ │ robot_ai.server (FastAPI)         │
 │ マイク      │ ──── 音声 ──────────▶ │  ├ 音声認識  faster-whisper (GPU) │
 │ スピーカー  │ ◀─── 返答テキスト＋音声 │  ├ 会話・画像認識 Ollama (GPU)    │
 └────────────┘                        │  └ 音声合成  VOICEVOX ENGINE      │
                                       └──────────────────────────────────┘
```

## この PC の構成（RTX 5060 Ti 8GB）

VRAM 8GB に 3 つの AI を同時に載せるため、次のように割り振ります。**既定の設定がこの構成に合わせてあるので、`config.toml` はそのままで大丈夫です。**

| 役割 | 使うもの | 動かす場所 | VRAM の目安 |
|---|---|---|---|
| 会話・画像認識 | Ollama + `gemma3:4b` | GPU | 約 4〜5GB |
| 音声認識 | Whisper `large-v3-turbo`（int8） | GPU | 約 1GB |
| 音声合成 | VOICEVOX **CPU版** | CPU | 0GB（短い文なら CPU で十分速い） |
| 画面表示・その他 | Windows | GPU | 約 0.5〜1GB |
| **合計** | | | **約 6.5〜7GB / 8GB** |

- **8GB を超えると**、Ollama がモデルの一部を CPU に回すため、返答が数倍遅くなります。ゲームや動画編集ソフトは閉じておいてください。
- 使用量は `nvidia-smi`（PowerShell で実行）か、タスクマネージャー →「パフォーマンス」→「GPU」→「専用 GPU メモリ」で確認できます。`ollama ps` で `100% GPU` と出ていれば、全部 GPU に載っています。
- 返答時間の目安：音声認識 0.5 秒前後＋考える 1〜3 秒＋声 0.5〜1 秒。実際の時間はチャットの各返答の下に表示されます。

### RTX 50 シリーズの注意
- **NVIDIA ドライバは最新版** にしてください（RTX 50 シリーズは新しいドライバと CUDA 12.8 以降が必要です）。
- Ollama も最新版を入れてください。
- 音声認識（faster-whisper）が GPU で動かないことがあります。その場合はログに「CPU に切り替えます」と出て、自動で CPU で動きます。CPU だと 1 回 2〜5 秒ほどかかるので、遅いと感じたら `[stt] model = "small"` にするか、ログを共有してください。

### Ollama の VRAM 節約設定（推奨）
Windows の「システム環境変数の編集」→「環境変数」で、ユーザー環境変数に次の 2 つを追加し、Ollama を再起動します。
| 変数名 | 値 | 効果 |
|---|---|---|
| `OLLAMA_FLASH_ATTENTION` | `1` | 会話の文脈に使うメモリを減らす |
| `OLLAMA_KV_CACHE_TYPE` | `q8_0` | 同上（精度への影響はほぼなし） |

---

## 1. 必要なソフトを入れる（最初の1回だけネットが必要）

1. **Python 3.11 以上**：https://www.python.org/ （インストール時に「Add python.exe to PATH」にチェック）
2. **Ollama**（ローカルLLM）：https://ollama.com/ からインストールし、モデルをダウンロードする
   ```powershell
   ollama pull gemma3:4b
   ```
3. **VOICEVOX**（音声合成）：https://voicevox.hiroshiba.jp/ から **CPU版** を入れて起動する（GPU の VRAM を会話AIに回すため）。起動しているあいだは `http://127.0.0.1:50021` で使えます。
   - 合成した音声を公開するときは「VOICEVOX:ずんだもん」のようにクレジット表記が必要です。
4. **このリポジトリ**を取得し、Python パッケージを入れる
   ```powershell
   git clone https://github.com/ehho58/PROJECT.git
   cd PROJECT
   git checkout ccr-8eaa5a0c-znnulk
   python -m venv .venv
   .venv\Scripts\activate
   pip install -r requirements.txt
   # 音声認識を GPU で動かすため（入れなくても CPU で動きますが遅くなります）
   pip install nvidia-cublas-cu12 "nvidia-cudnn-cu12==9.*"
   copy config.example.toml config.toml
   ```

5. 初回起動時に Whisper のモデル（約1.6GB）が自動でダウンロードされます。**一度起動すれば、それ以降はネットなしで動きます。**

## 2. まず PC だけで試す

```powershell
# キーボードで会話（マイクなし）
python -m robot_ai.cli --text

# 画像認識だけ試す（手元の写真を渡す）
python -m robot_ai.cli --text --image path\to\photo.jpg

# PC のマイクとスピーカーで会話（Enter で録音開始 → もう一度 Enter で送信）
python -m robot_ai.cli
```

## 3. スマホとつなぐ

```powershell
python -m robot_ai.server
```
起動すると `https://192.168.x.x:8443/` のような URL が表示されます。

1. スマホを **PC と同じ Wi-Fi** につなぎ、その URL をブラウザ（iPhone は Safari、Android は Chrome）で開く
2. 「この接続ではプライバシーが保護されません」と出る → 「詳細」→「アクセスする」
   （自宅内で使うために自分で作った証明書なので、この警告は想定どおりです）
3. 初回は Windows のファイアウォールの確認が出るので「プライベートネットワーク」を許可する
   出なかった／つながらない場合は、管理者権限の PowerShell で次を実行：
   ```powershell
   New-NetFirewallRule -DisplayName "robot-ai 8443" -Direction Inbound -Protocol TCP -LocalPort 8443 -Profile Private -Action Allow
   ```
4. 画面の使い方
   - **カメラ開始** → カメラの映像が出る（「切替」で前面／背面）
   - **🎤 タップして話す** → 話す → もう一度タップで送信 → ロボが声で答える
   - **👀 見て** → 今のカメラ画像を送り、何が写っているか説明してもらう
   - 「話すときにカメラ画像も送る」にチェック → 「これ何？」「この問題の解き方は？」のように、見せながら質問できる

右上の丸が緑なら準備完了です。赤のときは、画面に出る理由（Ollama が起動していない、モデルが未取得、など）を確認してください。

## 4. うまくいかないとき
| 症状 | 対処 |
|---|---|
| 返答まで 10 秒以上かかる | `ollama ps` で `100% GPU` になっているか確認。なっていなければ、ほかの GPU を使うアプリを閉じる／`num_ctx` を 2048 に下げる |
| ログに「GPU で読み込めませんでした… CPU に切り替えます」と出る | `pip install nvidia-cublas-cu12 "nvidia-cudnn-cu12==9.*"` を実行し、NVIDIA ドライバを更新する |
| 返答は出るが声が出ない | VOICEVOX が起動しているか確認。起動していないときはスマホ側の読み上げに切り替わります。iPhone はマナーモードを解除する |
| スマホでカメラ・マイクが使えない | URL が `https://` で始まっているか確認 |
| 日本語の認識が弱い | `[stt] compute_type` を `float16` にする（VRAM が約 0.6GB 増える） |
| 画像の説明がいまいち | `ollama pull qwen2.5vl:3b` して `[llm] model` を切り替えて比べる。12b 以上は 8GB に収まらないので遅くなる |

## 5. 設定の変更
- キャラクターや話し方：`config.toml` の `[llm] system_prompt`
- 声：`[tts] speaker`（VOICEVOX の話者 ID）と `speed`
- 会話をどこまで覚えておくか：`[conversation] max_history_turns`

---

## このあとの STEP（ソフト）
| STEP | 内容 |
|---|---|
| 1（今回） | ローカルで音声会話、スマホのカメラで画像認識 |
| 2 | 呼びかけ（ウェイクワード）だけで話し始める・ハンズフリー化、返答を文ごとに読み上げて待ち時間を短くする |
| 3 | 見守りモード：一定間隔で撮影 → 人の転倒・異常を検出したらスマホに通知。軽い物体検出（YOLO）を常時動かし、LLM は異常の確認にだけ使う |
| 4 | 自己学習：人や家のことを覚える、見せた物・家族の顔を覚える、注意されたことを直す（覚えたことはスマホで確認・削除できる） |
| 5 | ロボットの動作を「ツール」として LLM から呼べるようにする（最初はシミュレーター上の仮想ロボットで試す） |
| 6（実験） | 貯まった会話で小さな AI モデルを追加学習し、賢くなったかテストで確かめる |
