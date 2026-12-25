package vault

import (
	"crypto/aes"
	"crypto/cipher"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"sync"
)

const vaultFileName = "profiles.bin"

var ErrVaultTamperLocked = errors.New("无法解密配置库，已停止写入以保护原数据")

type StoredProfile struct {
	ID          string            `json:"id"`
	Name        string            `json:"name"`
	URL         string            `json:"url,omitempty"`
	Remote      bool              `json:"remote"`
	UpdatedAtMs int64             `json:"updatedAtMs"`
	Upload      int64             `json:"upload"`
	Download    int64             `json:"download"`
	Total       int64             `json:"total"`
	Expire      int64             `json:"expire"`
	ProxyCount  int               `json:"proxyCount"`
	GroupCount  int               `json:"groupCount"`
	RuleCount   int               `json:"ruleCount"`
	LastError   string            `json:"lastError,omitempty"`
	RawYAML     []byte            `json:"rawYaml"`
	Choices     map[string]string `json:"choices,omitempty"`
}

type State struct {
	ActiveProfileID string          `json:"activeProfileId"`
	Favorites       []string        `json:"favorites,omitempty"`
	Profiles        []StoredProfile `json:"profiles,omitempty"`
}

type Vault struct {
	mu     sync.Mutex
	dir    string
	aead   cipher.AEAD
	locked bool
}

func New(dir string, rawKey []byte) (*Vault, error) {
	if len(rawKey) != 32 {
		return nil, errors.New("AES-256 密钥长度必须为 32 字节")
	}
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return nil, err
	}
	block, err := aes.NewCipher(rawKey)
	if err != nil {
		return nil, err
	}
	aead, err := cipher.NewGCMWithRandomNonce(block)
	if err != nil {
		return nil, err
	}
	return &Vault{dir: dir, aead: aead}, nil
}

func (v *Vault) IsLocked() bool {
	v.mu.Lock()
	defer v.mu.Unlock()
	return v.locked
}

func (v *Vault) Load() (State, error) {
	v.mu.Lock()
	defer v.mu.Unlock()

	if v.locked {
		return State{}, ErrVaultTamperLocked
	}
	path := filepath.Join(v.dir, vaultFileName)
	cipherBytes, err := os.ReadFile(path)
	if errors.Is(err, os.ErrNotExist) {
		return State{}, nil
	}
	if err != nil {
		return State{}, errors.New("读取本地加密配置库失败")
	}
	plain, err := v.aead.Open(nil, nil, cipherBytes, nil)
	if err != nil {
		v.locked = true
		return State{}, ErrVaultTamperLocked
	}
	var st State
	if err := json.Unmarshal(plain, &st); err != nil {
		v.locked = true
		return State{}, ErrVaultTamperLocked
	}
	return st, nil
}

func (v *Vault) Save(st State) error {
	v.mu.Lock()
	defer v.mu.Unlock()

	if v.locked {
		return ErrVaultTamperLocked
	}
	plain, err := json.Marshal(st)
	if err != nil {
		return err
	}
	sealed := v.aead.Seal(nil, nil, plain, nil)

	tmp, err := os.CreateTemp(v.dir, ".profiles-*.tmp")
	if err != nil {
		return errors.New("无法写入本地加密配置库临时文件")
	}
	tmpName := tmp.Name()
	defer os.Remove(tmpName)

	if _, err := tmp.Write(sealed); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Sync(); err != nil {
		_ = tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	if err := os.Rename(tmpName, filepath.Join(v.dir, vaultFileName)); err != nil {
		return errors.New("原子替换加密配置库失败")
	}
	return nil
}
