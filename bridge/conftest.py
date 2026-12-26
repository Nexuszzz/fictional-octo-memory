import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent))  # so "python -m pytest" works from inside bridge/
