package vault_test

import (
	"bytes"
	"crypto/rand"
	"os"
	"path/filepath"
	"testing"

	"myclashcore/vault"
)

func TestVaultAtomicSaveLoadAndTamperLock(t *testing.T) {
	dir := t.TempDir()
	key := make([]byte, 32)
	if _, err := rand.Read(key); err != nil {
		t.Fatal(err)
	}

	v, err := vault.New(dir, key)
	if err != nil {
		t.Fatalf("new vault: %v", err)
	}

	// Empty vault load returns default state without error or lock
	initial, err := v.Load()
	if err != nil || v.IsLocked() || len(initial.Profiles) != 0 {
		t.Fatalf("unexpected initial state: err=%v locked=%v profiles=%d", err, v.IsLocked(), len(initial.Profiles))
	}

	want := vault.State{
		ActiveProfileID: "p-hk",
		Favorites:       []string{"香港 01 · IEPL"},
		Profiles: []vault.StoredProfile{
			{
				ID:      "p-hk",
				Name:    "Main Sub",
				URL:     "https://sub.example.com/clash.yaml",
				Remote:  true,
				RawYAML: []byte("proxies:\n  - name: hk\n"),
				Choices: map[string]string{"节点选择": "香港 01 · IEPL"},
			},
		},
	}
	if err := v.Save(want); err != nil {
		t.Fatalf("save failed: %v", err)
	}

	loaded, err := v.Load()
	if err != nil {
		t.Fatalf("load failed: %v", err)
	}
	if loaded.ActiveProfileID != "p-hk" || len(loaded.Profiles) != 1 || !bytes.Equal(loaded.Profiles[0].RawYAML, want.Profiles[0].RawYAML) {
		t.Fatalf("loaded state mismatch: %+v", loaded)
	}

	// Tamper with profiles.bin and verify Load locks further Save calls
	binPath := filepath.Join(dir, "profiles.bin")
	cipherBytes, err := os.ReadFile(binPath)
	if err != nil {
		t.Fatal(err)
	}
	tampered := append([]byte(nil), cipherBytes...)
	tampered[len(tampered)-3] ^= 0xAA
	if err := os.WriteFile(binPath, tampered, 0o600); err != nil {
		t.Fatal(err)
	}

	if _, err := v.Load(); err == nil {
		t.Fatalf("expected load error on tampered profiles.bin")
	}
	if !v.IsLocked() {
		t.Fatalf("expected vault to enter tamper-protection lock")
	}

	// Save while locked must fail and must NOT overwrite the existing file bytes on disk
	if err := v.Save(want); err == nil {
		t.Fatalf("expected save to be refused while vault is locked")
	}
	afterSaveAttempt, err := os.ReadFile(binPath)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(afterSaveAttempt, tampered) {
		t.Fatalf("locked vault must preserve original file on disk without overwriting")
	}
}
