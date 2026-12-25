package engine

import (
	"context"
	"errors"
	"net/http"
	"slices"
	"strings"
	"time"

	"myclashcore/profile"
	"myclashcore/vault"
)

// Keep raw subscription data inside Go. Only an opaque request ID crosses JNI.
// The Android owner serializes begin/commit/cancel, never the network request.
type download struct {
	ctx                  context.Context
	cancel               context.CancelFunc
	profileID, name, url string
	transport            http.RoundTripper
	started, ready       bool
	raw                  []byte
	quota                profile.QuotaInfo
	sanitized            profile.SanitizedResult
	err                  error
}

func (m *Manager) newDownloadLocked(ctx context.Context, req ActionRequest) (*download, error) {
	d := &download{profileID: req.ProfileID, name: strings.TrimSpace(req.Name), url: strings.TrimSpace(req.URL), transport: m.httpTransport}
	if d.profileID != "" {
		i := slices.IndexFunc(m.state.Profiles, func(p vault.StoredProfile) bool { return p.ID == d.profileID })
		if i < 0 {
			return nil, errors.New("未找到指定订阅")
		}
		p := m.state.Profiles[i]
		if !p.Remote {
			return nil, errors.New("本地文件订阅不支持远程刷新")
		}
		d.url = p.URL
	}
	if err := profile.ValidateHTTPSURL(d.url); err != nil {
		return nil, err
	}
	d.ctx, d.cancel = context.WithTimeout(ctx, 25*time.Second)
	return d, nil
}

func (d *download) fetch() {
	defer d.cancel()
	var host string
	d.raw, d.quota, host, d.err = profile.FetchRemoteYAML(d.ctx, d.url, d.transport)
	if d.err != nil {
		return
	}
	if d.name == "" {
		d.name = host
	}
	d.sanitized, d.err = profile.SanitizeYAML(d.raw, profile.SanitizeOptions{Mode: "rule", MixedPort: 7890})
}

func (m *Manager) applyDownload(d *download) error {
	err := d.err
	if err == nil {
		err = validateParsed(d.sanitized)
	}
	if err != nil {
		if d.profileID != "" {
			m.recordProfileError(d.profileID, err.Error())
		}
		return err
	}
	apply := func(p *vault.StoredProfile) {
		p.RawYAML, p.UpdatedAtMs = d.raw, time.Now().UnixMilli()
		p.Upload, p.Download, p.Total, p.Expire = d.quota.Upload, d.quota.Download, d.quota.Total, d.quota.Expire
		p.ProxyCount, p.GroupCount, p.RuleCount = d.sanitized.ProxyCount, d.sanitized.GroupCount, d.sanitized.RuleCount
		p.LastError = ""
	}
	if d.profileID == "" {
		p := vault.StoredProfile{ID: randomTokenHex(8), Name: d.name, URL: d.url, Remote: true, Choices: make(map[string]string)}
		apply(&p)
		return m.addProfile(p, "远程", d.sanitized)
	}
	return m.updateProfile(d.profileID, false, func(next *vault.State, i int) string {
		apply(&next.Profiles[i])
		return "订阅 [" + next.Profiles[i].Name + "] 已刷新"
	})
}

func (m *Manager) downloadAndApply(ctx context.Context, req ActionRequest) error {
	m.mu.RLock()
	d, err := m.newDownloadLocked(ctx, req)
	m.mu.RUnlock()
	if err != nil {
		return err
	}
	d.fetch()
	return m.applyDownload(d)
}

func (m *Manager) beginDownload(req ActionRequest) error {
	m.mu.Lock()
	defer m.mu.Unlock()
	if req.RequestID <= 0 || m.downloads[req.RequestID] != nil || len(m.downloads) >= 4 {
		return errors.New("订阅任务繁忙，请稍后重试")
	}
	d, err := m.newDownloadLocked(context.Background(), req)
	if err != nil {
		return err
	}
	m.downloads[req.RequestID] = d
	return nil
}

func (m *Manager) fetchDownload(id int64) error {
	m.mu.Lock()
	d := m.downloads[id]
	if d == nil || d.started {
		m.mu.Unlock()
		return errors.New("订阅任务已失效")
	}
	d.started = true
	m.mu.Unlock()
	d.fetch()
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.downloads[id] != d {
		return context.Canceled
	}
	// Defer publishing errors until the owner confirms this is still the latest request.
	d.ready = true
	return nil
}

func (m *Manager) commitDownload(id int64) error {
	m.mu.Lock()
	d := m.downloads[id]
	if d == nil || !d.ready {
		m.mu.Unlock()
		return errors.New("订阅任务尚未完成或已取消")
	}
	delete(m.downloads, id)
	m.mu.Unlock()
	return m.applyDownload(d)
}

func (m *Manager) cancelDownload(id int64) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if d := m.downloads[id]; d != nil {
		delete(m.downloads, id)
		d.cancel()
	}
}
