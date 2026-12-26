// Zen's installed Android clients use the single-endpoint JSON accepted by
// Xray before 26.12.22. Only adapt that JSON, leaving Build and validation
// to the same Xray code that processes native flat settings.
package conf

import (
	"bytes"
	"encoding/json"
	"errors"
)

func (c *VLessOutboundConfig) UnmarshalJSON(data []byte) error {
	type flat VLessOutboundConfig
	return zenSettings(data, "vnext", (*flat)(c))
}

func (c *SocksClientConfig) UnmarshalJSON(data []byte) error {
	type flat SocksClientConfig
	return zenSettings(data, "servers", (*flat)(c))
}

func zenSettings(data []byte, key string, dst any) error {
	var fields map[string]json.RawMessage
	if err := json.Unmarshal(data, &fields); err != nil {
		return err
	}
	legacy, ok := fields[key]
	if !ok {
		return json.Unmarshal(data, dst)
	}
	var endpoints []struct {
		Address string                       `json:"address"`
		Port    uint16                       `json:"port"`
		Users   []map[string]json.RawMessage `json:"users"`
	}
	dec := json.NewDecoder(bytes.NewReader(legacy))
	dec.DisallowUnknownFields()
	if len(fields) != 1 || dec.Decode(&endpoints) != nil || len(endpoints) != 1 {
		return errors.New("Zen: expected exactly one endpoint without mixed flat settings")
	}
	ep := endpoints[0]
	if ep.Address == "" || ep.Port == 0 || len(ep.Users) > 1 || (key == "vnext" && len(ep.Users) != 1) {
		return errors.New("Zen: invalid endpoint or user count")
	}
	out := map[string]any{"address": ep.Address, "port": ep.Port}
	if len(ep.Users) == 1 {
		user := ep.Users[0]
		if user == nil {
			return errors.New("Zen: missing user")
		}
		for k, v := range user {
			switch k {
			case "level", "email":
			case "id", "flow", "encryption", "seed", "reverse", "testpre", "testseed":
				if key != "vnext" {
					return errors.New("Zen: invalid SOCKS field")
				}
			case "user", "pass":
				if key != "servers" {
					return errors.New("Zen: invalid VLESS field")
				}
			default:
				return errors.New("Zen: unexpected user field")
			}
			out[k] = v
		}
	}
	flat, err := json.Marshal(out)
	if err != nil {
		return err
	}
	return json.Unmarshal(flat, dst)
}
