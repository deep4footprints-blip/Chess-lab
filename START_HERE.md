# Start Here

## 1. Install Python dependencies
```bash
python -m venv .venv
# Windows PowerShell: .venv\\Scripts\\Activate.ps1
# macOS/Linux: source .venv/bin/activate
pip install -r requirements.txt
```

## 2. Install a local UCI engine
Install LCZero and a compatible neural-network weight file. Confirm the executable starts from a terminal. If `lc0` is not on PATH, copy its full executable path.

## 3. Launch Chess Lab
```bash
streamlit run app.py
```

## 4. Connect Lichess
Create a personal access token with the minimum read-only permissions needed. Enter the username and token in the app sidebar, then select **Verify token & import games**. Never commit the token or paste it into an issue.

## 5. Analyze
Choose a game, move the ply slider to a position, set engine path/depth/MultiPV/Contempt values, then click **Analyze current position**.

The current sharpness value is an experimental expected-score sensitivity proxy across Contempt settings. It is not represented as the exact LCZero Live metric.
