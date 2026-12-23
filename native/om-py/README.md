# om-py (PocketPy v2.2.1)

Ultra-lightweight embedded Python 3 runner for OpenManager on Android (no root, no Termux required).

- Upstream: https://github.com/pocketpy/pocketpy (release `v2.2.1`, MIT License)
- `pocketpy.h` SHA-256: `4a761b5891bcdb88a4caba735e05a830ea7db1579e5facd398c155796a0e80a4`
- `pocketpy.c` SHA-256: `195e4401002afd4ff15d8ece0632bfc6695079e9813baf26f4842b7b8ac3bdd2`
- `LICENSE` SHA-256: `5ad14c41f26ed1b8c9a0039ae566bc7ce00277aec1634220eae5db2bb8fc54ef`
- Built as `lib/<abi>/libom_py.so` with 16 KB page alignment (`-Wl,-z,max-page-size=16384`) and symlinked into `files/om-box/bin/{om-py,python3,python}` at the end of `PATH` (so any system/Termux CPython always takes priority when available).
