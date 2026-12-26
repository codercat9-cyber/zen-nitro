package conf

import (
	"encoding/json"
	"reflect"
	"testing"
)

func TestZenSameSettings(t *testing.T) {
	const addr = `"address":"example.org","port":443`
	const vless = `"id":"12345678-1234-4234-8234-123456789abc","flow":"xtls-rprx-vision","encryption":"none","level":4,"email":"test@example.org"`
	const socks = `"user":"demo","pass":"example","level":3`
	for _, tc := range []struct {
		key, fields string
		newConfig   func() any
	}{
		{"vnext", vless, func() any { return new(VLessOutboundConfig) }},
		{"servers", socks, func() any { return new(SocksClientConfig) }},
		{"servers", "", func() any { return new(SocksClientConfig) }},
	} {
		flat, nested := addr, addr
		if tc.fields != "" {
			flat += "," + tc.fields
			nested += `,"users":[{` + tc.fields + `}]`
		}
		a, b := tc.newConfig(), tc.newConfig()
		if err := json.Unmarshal([]byte("{"+flat+"}"), a); err != nil {
			t.Fatal(err)
		}
		if err := json.Unmarshal([]byte(`{"`+tc.key+`":[{`+nested+`}]}`), b); err != nil {
			t.Fatal(err)
		}
		if !reflect.DeepEqual(a, b) {
			t.Fatalf("%s settings changed", tc.key)
		}
	}
}

func TestZenRejectAmbiguousSettings(t *testing.T) {
	for _, raw := range []string{
		`{"vnext":[]}`, `{"vnext":[{},{}]}`, `{"vnext":[{"address":"a","port":443}]}`,
		`{"vnext":[{"address":"a","port":443,"users":[{},{}]}]}`,
		`{"vnext":[{"address":"a","port":443,"users":[{"address":"b"}]}]}`,
		`{"vnext":[{"address":"a","port":443,"users":[{"id":"test"}]}],"port":1}`,
		`{"vnext":[{"address":"a","port":70000,"users":[{"id":"test"}]}]}`,
	} {
		if json.Unmarshal([]byte(raw), new(VLessOutboundConfig)) == nil {
			t.Fatalf("invalid VLESS settings accepted: %s", raw)
		}
	}
	for _, raw := range []string{`{"servers":[{"address":"a","port":80,"users":[{},{}]}]}`, `{"servers":null}`, `{"servers":[{"address":"a","port":80,"users":[null]}]}`} {
		if json.Unmarshal([]byte(raw), new(SocksClientConfig)) == nil {
			t.Fatalf("invalid SOCKS settings accepted: %s", raw)
		}
	}
}
