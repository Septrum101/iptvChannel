package config

import "sync"

// Hot holds runtime-editable settings that the admin console can change
// without a restart. Values persist in the settings table and override the
// file-based config at startup.
type Hot struct {
	mu            sync.RWMutex
	abilityString string
	externalAddr  string
}

// NewHot creates the hot-settings holder.
func NewHot(abilityString, externalAddr string) *Hot {
	return &Hot{abilityString: abilityString, externalAddr: externalAddr}
}

// AbilityString returns the live upstream abilityString.
func (h *Hot) AbilityString() string {
	h.mu.RLock()
	defer h.mu.RUnlock()
	return h.abilityString
}

// SetAbilityString updates the abilityString.
func (h *Hot) SetAbilityString(v string) {
	h.mu.Lock()
	h.abilityString = v
	h.mu.Unlock()
}

// ExternalAddr returns the live external address used to build play URLs.
func (h *Hot) ExternalAddr() string {
	h.mu.RLock()
	defer h.mu.RUnlock()
	return h.externalAddr
}

// SetExternalAddr updates the external address.
func (h *Hot) SetExternalAddr(v string) {
	h.mu.Lock()
	h.externalAddr = v
	h.mu.Unlock()
}
