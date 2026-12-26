package com.vayunmathur.web.platform

/**
 * Document-start JavaScript polyfill implementing the W3C WebHID API (`navigator.hid`)
 * over the browser-verified `WebMessageListener` bridge (`window.__maWebHid`).
 */
internal object WebHidJs {

    const val CHANNEL_NAME = "__maWebHid"

    val SCRIPT: String = """
(function() {
  if (window !== window.top) return;
  if (window.__maWebHidInstalled) return;
  var ch = window.$CHANNEL_NAME;
  if (!ch || typeof ch.postMessage !== 'function') return;

  var proto = (location.protocol || '').toLowerCase();
  var host = (location.hostname || '').toLowerCase();
  var isLoopback = host === 'localhost' || host === '127.0.0.1' || host === '[::1]' || host === '::1' || host.endsWith('.localhost');
  var secure = window.isSecureContext === true || proto === 'https:' || (proto === 'http:' && isLoopback);
  if (!secure) return;
  window.__maWebHidInstalled = true;

  var nextId = 1;
  var pending = new Map();
  var deviceCache = new Map();

  function makeError(err) {
    var name = (err && err.name) || 'UnknownError';
    var msg = (err && err.message) || name;
    if (name === 'TypeError') return new TypeError(msg);
    try { return new DOMException(msg, name); } catch (_) {
      var e = new Error(msg);
      e.name = name;
      return e;
    }
  }

  function toBase64(data) {
    if (data == null) return '';
    var bytes;
    if (data instanceof ArrayBuffer) bytes = new Uint8Array(data);
    else if (ArrayBuffer.isView(data)) bytes = new Uint8Array(data.buffer, data.byteOffset, data.byteLength);
    else throw new TypeError('Expected BufferSource');
    var len = bytes.length;
    if (len === 0) return '';
    var CHUNK = 0x8000;
    var parts = [];
    for (var i = 0; i < len; i += CHUNK) {
      parts.push(String.fromCharCode.apply(null, bytes.subarray(i, Math.min(i + CHUNK, len))));
    }
    return btoa(parts.join(''));
  }

  function fromBase64DataView(b64) {
    if (!b64) return new DataView(new ArrayBuffer(0));
    var bin = atob(b64);
    var len = bin.length;
    var bytes = new Uint8Array(len);
    for (var i = 0; i < len; i++) bytes[i] = bin.charCodeAt(i);
    return new DataView(bytes.buffer);
  }

  var initSent = false;
  var initScheduled = false;

  function sendInit() {
    if (initSent) return;
    initSent = true;
    try { ch.postMessage(JSON.stringify({ id: 0, op: 'init' })); } catch (_) {}
  }

  function scheduleInit() {
    if (initSent || initScheduled) return;
    initScheduled = true;
    if (document.readyState === 'loading') {
      document.addEventListener('DOMContentLoaded', function() {
        setTimeout(sendInit, 0);
      }, { once: true });
    } else {
      setTimeout(sendInit, 0);
    }
  }

  function rpc(op, payload) {
    initSent = true;
    return new Promise(function(resolve, reject) {
      var id = nextId++;
      pending.set(id, { resolve: resolve, reject: reject });
      try {
        ch.postMessage(JSON.stringify(Object.assign({ id: id, op: op }, payload || {})));
      } catch (e) {
        pending.delete(id);
        reject(e);
      }
    });
  }

  function HIDConnectionEvent(type, init) {
    var ev = new Event(type, init);
    Object.setPrototypeOf(ev, HIDConnectionEvent.prototype);
    ev.device = (init && init.device) || null;
    return ev;
  }
  HIDConnectionEvent.prototype = Object.create(Event.prototype);
  HIDConnectionEvent.prototype.constructor = HIDConnectionEvent;

  function HIDInputReportEvent(type, init) {
    var ev = new Event(type, init);
    Object.setPrototypeOf(ev, HIDInputReportEvent.prototype);
    ev.device = (init && init.device) || null;
    ev.reportId = (init && init.reportId) | 0;
    ev.data = (init && init.data) || new DataView(new ArrayBuffer(0));
    return ev;
  }
  HIDInputReportEvent.prototype = Object.create(Event.prototype);
  HIDInputReportEvent.prototype.constructor = HIDInputReportEvent;

  function applySnapshot(dev, s) {
    dev._deviceId = s.deviceId | 0;
    dev._deviceKey = String(s.deviceKey || '');
    dev._interfaceNumber = s.interfaceNumber | 0;
    dev.vendorId = s.vendorId | 0;
    dev.productId = s.productId | 0;
    dev.productName = String(s.productName || '');
    dev.opened = Boolean(s.opened);
    dev.collections = Array.isArray(s.collections) ? s.collections : [];
    return dev;
  }

  function HIDDevice(snapshot) {
    var target = new EventTarget();
    Object.setPrototypeOf(target, HIDDevice.prototype);
    target._oninputreport = null;
    applySnapshot(target, snapshot);
    return target;
  }
  HIDDevice.prototype = Object.create(EventTarget.prototype);
  HIDDevice.prototype.constructor = HIDDevice;

  Object.defineProperty(HIDDevice.prototype, 'oninputreport', {
    get: function() { return this._oninputreport; },
    set: function(fn) {
      if (this._oninputreport) this.removeEventListener('inputreport', this._oninputreport);
      this._oninputreport = typeof fn === 'function' ? fn : null;
      if (this._oninputreport) this.addEventListener('inputreport', this._oninputreport);
    },
    configurable: true,
    enumerable: true
  });

  HIDDevice.prototype.open = function() {
    var self = this;
    return rpc('open', { deviceId: self._deviceId, deviceKey: self._deviceKey, interfaceNumber: self._interfaceNumber }).then(function(res) {
      if (res && res.device) applySnapshot(self, res.device);
      else self.opened = true;
    });
  };

  HIDDevice.prototype.close = function() {
    var self = this;
    return rpc('close', { deviceId: self._deviceId, deviceKey: self._deviceKey, interfaceNumber: self._interfaceNumber }).then(function() {
      self.opened = false;
    });
  };

  HIDDevice.prototype.forget = function() {
    var self = this;
    return rpc('forget', { deviceId: self._deviceId, deviceKey: self._deviceKey, interfaceNumber: self._interfaceNumber }).then(function() {
      self.opened = false;
      deviceCache.delete(self._deviceKey);
    });
  };

  HIDDevice.prototype.sendReport = function(reportId, data) {
    var self = this;
    var b64;
    try { b64 = toBase64(data); } catch (e) { return Promise.reject(e); }
    return rpc('sendReport', {
      deviceId: self._deviceId,
      deviceKey: self._deviceKey,
      interfaceNumber: self._interfaceNumber,
      reportId: reportId & 0xFF,
      data: b64
    }).then(function() {});
  };

  HIDDevice.prototype.sendFeatureReport = function(reportId, data) {
    var self = this;
    var b64;
    try { b64 = toBase64(data); } catch (e) { return Promise.reject(e); }
    return rpc('sendFeatureReport', {
      deviceId: self._deviceId,
      deviceKey: self._deviceKey,
      interfaceNumber: self._interfaceNumber,
      reportId: reportId & 0xFF,
      data: b64
    }).then(function() {});
  };

  HIDDevice.prototype.receiveFeatureReport = function(reportId) {
    var self = this;
    return rpc('receiveFeatureReport', {
      deviceId: self._deviceId,
      deviceKey: self._deviceKey,
      interfaceNumber: self._interfaceNumber,
      reportId: reportId & 0xFF
    }).then(function(res) {
      return fromBase64DataView(res && res.data);
    });
  };

  function upsertDevice(snapshot) {
    if (!snapshot) return null;
    var key = String(snapshot.deviceKey || snapshot.deviceId);
    var existing = deviceCache.get(key);
    if (existing) return applySnapshot(existing, snapshot);
    var created = new HIDDevice(snapshot);
    deviceCache.set(key, created);
    return created;
  }

  function HID() {
    var target = new EventTarget();
    Object.setPrototypeOf(target, HID.prototype);
    target._onconnect = null;
    target._ondisconnect = null;
    return target;
  }
  HID.prototype = Object.create(EventTarget.prototype);
  HID.prototype.constructor = HID;

  HID.prototype.addEventListener = function(type, listener, options) {
    if (type === 'connect' || type === 'disconnect') scheduleInit();
    return EventTarget.prototype.addEventListener.apply(this, arguments);
  };

  ['connect', 'disconnect'].forEach(function(evName) {
    Object.defineProperty(HID.prototype, 'on' + evName, {
      get: function() { return this['_on' + evName]; },
      set: function(fn) {
        var cur = this['_on' + evName];
        if (cur) this.removeEventListener(evName, cur);
        this['_on' + evName] = typeof fn === 'function' ? fn : null;
        if (this['_on' + evName]) this.addEventListener(evName, this['_on' + evName]);
      },
      configurable: true,
      enumerable: true
    });
  });

  HID.prototype.getDevices = function() {
    return rpc('getDevices', {}).then(function(res) {
      return (res.devices || []).map(upsertDevice);
    });
  };

  HID.prototype.requestDevice = function(options) {
    if (!options || !Array.isArray(options.filters)) {
      return Promise.reject(new TypeError("Failed to execute 'requestDevice' on 'HID': required member filters is undefined."));
    }
    var mapFilter = function(f) {
      if (!f || typeof f !== 'object') throw new TypeError('Invalid HIDDeviceFilter');
      var out = {};
      if (f.vendorId !== undefined) out.vendorId = f.vendorId | 0;
      if (f.productId !== undefined) out.productId = f.productId | 0;
      if (f.usagePage !== undefined) out.usagePage = f.usagePage | 0;
      if (f.usage !== undefined) out.usage = f.usage | 0;
      return out;
    };
    var filters = options.filters.map(mapFilter);
    var exclusionFilters = Array.isArray(options.exclusionFilters) ? options.exclusionFilters.map(mapFilter) : [];
    return rpc('requestDevice', { filters: filters, exclusionFilters: exclusionFilters }).then(function(res) {
      if (res && res.device) return [upsertDevice(res.device)];
      return (res && res.devices ? res.devices : []).map(upsertDevice);
    });
  };

  var hidInstance = new HID();

  ch.onmessage = function(e) {
    var msg;
    try { msg = JSON.parse(e.data); } catch (_) { return; }
    if (!msg) return;
    if (msg.type === 'inputreport') {
      var dev = deviceCache.get(String(msg.deviceKey || ''));
      if (dev) {
        dev.dispatchEvent(new HIDInputReportEvent('inputreport', {
          device: dev,
          reportId: msg.reportId | 0,
          data: fromBase64DataView(msg.data)
        }));
      }
      return;
    }
    if (msg.type === 'event') {
      var d = upsertDevice(msg.device);
      if (d) {
        if (msg.event === 'disconnect') d.opened = false;
        hidInstance.dispatchEvent(new HIDConnectionEvent(msg.event, { device: d }));
      }
      return;
    }
    var entry = pending.get(msg.id);
    if (!entry) return;
    pending.delete(msg.id);
    if (msg.error) entry.reject(makeError(msg.error));
    else entry.resolve(msg.result || {});
  };

  try {
    Object.defineProperty(navigator, 'hid', {
      value: hidInstance,
      configurable: true,
      enumerable: true
    });
  } catch (_) {
    try { navigator.hid = hidInstance; } catch (__) {}
  }

  window.HID = HID;
  window.HIDDevice = HIDDevice;
  window.HIDConnectionEvent = HIDConnectionEvent;
  window.HIDInputReportEvent = HIDInputReportEvent;
})();
""".trimIndent()
}
