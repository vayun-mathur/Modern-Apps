package com.vayunmathur.web.platform

/**
 * Document-start JavaScript polyfill implementing the W3C WebUSB API (`navigator.usb`)
 * over the browser-verified `WebViewCompat.addWebMessageListener` bridge (`window.__maWebUsb`).
 *
 * Exposes `navigator.usb` only in secure contexts (`https://` or loopback `http://localhost`,
 * `http://127.0.0.1`, `http://[::1]`). Native independently verifies the frame origin via
 * `WebMessageListener`'s `sourceOrigin` on every request.
 */
internal object WebUsbJs {

    const val CHANNEL_NAME = "__maWebUsb"

    val SCRIPT: String = """
(function() {
  if (window !== window.top) return;
  if (window.__maWebUsbInstalled) return;
  var ch = window.$CHANNEL_NAME;
  if (!ch || typeof ch.postMessage !== 'function') return;

  var proto = (location.protocol || '').toLowerCase();
  var host = (location.hostname || '').toLowerCase();
  var isLoopback = host === 'localhost' || host === '127.0.0.1' || host === '[::1]' || host === '::1' || host.endsWith('.localhost');
  var secure = window.isSecureContext === true || proto === 'https:' || (proto === 'http:' && isLoopback);
  if (!secure) return;
  window.__maWebUsbInstalled = true;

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
    if (data instanceof ArrayBuffer) {
      bytes = new Uint8Array(data);
    } else if (ArrayBuffer.isView(data)) {
      bytes = new Uint8Array(data.buffer, data.byteOffset, data.byteLength);
    } else {
      throw new TypeError('Expected BufferSource');
    }
    var len = bytes.length;
    if (len === 0) return '';
    var CHUNK = 0x8000;
    var parts = [];
    for (var i = 0; i < len; i += CHUNK) {
      var slice = bytes.subarray(i, Math.min(i + CHUNK, len));
      parts.push(String.fromCharCode.apply(null, slice));
    }
    return btoa(parts.join(''));
  }

  function fromBase64(b64) {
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
        var msg = Object.assign({ id: id, op: op }, payload || {});
        ch.postMessage(JSON.stringify(msg));
      } catch (e) {
        pending.delete(id);
        reject(e);
      }
    });
  }

  function USBEndpoint(d) {
    this.endpointNumber = d.endpointNumber | 0;
    this.direction = d.direction || 'in';
    this.type = d.type || 'bulk';
    this.packetSize = d.packetSize | 0;
  }

  function USBAlternateInterface(d) {
    this.alternateSetting = d.alternateSetting | 0;
    this.interfaceClass = d.interfaceClass | 0;
    this.interfaceSubclass = d.interfaceSubclass | 0;
    this.interfaceProtocol = d.interfaceProtocol | 0;
    this.interfaceName = d.interfaceName == null ? null : String(d.interfaceName);
    this.endpoints = (d.endpoints || []).map(function(ep) { return new USBEndpoint(ep); });
  }

  function USBInterface(d) {
    this.interfaceNumber = d.interfaceNumber | 0;
    this.alternates = (d.alternates || []).map(function(a) { return new USBAlternateInterface(a); });
    var sel = d.selectedAlternateSetting | 0;
    this.alternate = this.alternates.find(function(a) { return a.alternateSetting === sel; }) || this.alternates[0] || null;
    this.claimed = Boolean(d.claimed);
  }

  function USBConfiguration(d) {
    this.configurationValue = d.configurationValue | 0;
    this.configurationName = d.configurationName == null ? null : String(d.configurationName);
    this.interfaces = (d.interfaces || []).map(function(i) { return new USBInterface(i); });
  }

  function USBInTransferResult(status, data) {
    this.status = status || 'ok';
    this.data = data || new DataView(new ArrayBuffer(0));
  }

  function USBOutTransferResult(status, bytesWritten) {
    this.status = status || 'ok';
    this.bytesWritten = bytesWritten | 0;
  }

  function USBIsochronousInTransferPacket(status, data) {
    this.status = status || 'ok';
    this.data = data || new DataView(new ArrayBuffer(0));
  }

  function USBIsochronousInTransferResult(packets, data) {
    this.packets = packets || [];
    this.data = data || new DataView(new ArrayBuffer(0));
  }

  function USBIsochronousOutTransferPacket(status, bytesWritten) {
    this.status = status || 'ok';
    this.bytesWritten = bytesWritten | 0;
  }

  function USBIsochronousOutTransferResult(packets) {
    this.packets = packets || [];
  }

  function USBConnectionEvent(type, init) {
    var ev = new Event(type, init);
    Object.setPrototypeOf(ev, USBConnectionEvent.prototype);
    ev.device = (init && init.device) || null;
    return ev;
  }
  USBConnectionEvent.prototype = Object.create(Event.prototype);
  USBConnectionEvent.prototype.constructor = USBConnectionEvent;

  function applyDeviceSnapshot(dev, s) {
    dev._deviceId = s.deviceId | 0;
    dev._deviceKey = String(s.deviceKey || '');
    dev.usbVersionMajor = s.usbVersionMajor | 0;
    dev.usbVersionMinor = s.usbVersionMinor | 0;
    dev.usbVersionSubminor = s.usbVersionSubminor | 0;
    dev.deviceClass = s.deviceClass | 0;
    dev.deviceSubclass = s.deviceSubclass | 0;
    dev.deviceProtocol = s.deviceProtocol | 0;
    dev.vendorId = s.vendorId | 0;
    dev.productId = s.productId | 0;
    dev.deviceVersionMajor = s.deviceVersionMajor | 0;
    dev.deviceVersionMinor = s.deviceVersionMinor | 0;
    dev.deviceVersionSubminor = s.deviceVersionSubminor | 0;
    dev.manufacturerName = s.manufacturerName == null ? null : String(s.manufacturerName);
    dev.productName = s.productName == null ? null : String(s.productName);
    dev.serialNumber = s.serialNumber == null ? null : String(s.serialNumber);
    dev.configurations = (s.configurations || []).map(function(c) { return new USBConfiguration(c); });
    dev.opened = Boolean(s.opened);
    var activeVal = s.activeConfigurationValue;
    if (activeVal != null) {
      dev.configuration = dev.configurations.find(function(c) { return c.configurationValue === activeVal; }) || null;
    } else if (dev.configurations.length > 0) {
      dev.configuration = dev.configurations[0];
    } else {
      dev.configuration = null;
    }
    return dev;
  }

  function USBDevice(snapshot) {
    applyDeviceSnapshot(this, snapshot);
  }

  function upsertDevice(snapshot) {
    if (!snapshot) return null;
    var key = String(snapshot.deviceKey || snapshot.deviceId);
    var existing = deviceCache.get(key);
    if (existing) return applyDeviceSnapshot(existing, snapshot);
    var created = new USBDevice(snapshot);
    deviceCache.set(key, created);
    return created;
  }

  USBDevice.prototype.open = function() {
    var self = this;
    return rpc('open', { deviceId: self._deviceId, deviceKey: self._deviceKey }).then(function(res) {
      if (res && res.device) applyDeviceSnapshot(self, res.device);
      else self.opened = true;
    });
  };

  USBDevice.prototype.close = function() {
    var self = this;
    return rpc('close', { deviceId: self._deviceId, deviceKey: self._deviceKey }).then(function() {
      self.opened = false;
      if (self.configuration) {
        self.configuration.interfaces.forEach(function(i) { i.claimed = false; });
      }
    });
  };

  USBDevice.prototype.forget = function() {
    var self = this;
    return rpc('forget', { deviceId: self._deviceId, deviceKey: self._deviceKey }).then(function() {
      self.opened = false;
      deviceCache.delete(self._deviceKey);
    });
  };

  USBDevice.prototype.selectConfiguration = function(configurationValue) {
    var self = this;
    return rpc('selectConfiguration', {
      deviceId: self._deviceId,
      deviceKey: self._deviceKey,
      configurationValue: configurationValue | 0
    }).then(function(res) {
      if (res && res.device) applyDeviceSnapshot(self, res.device);
    });
  };

  USBDevice.prototype.claimInterface = function(interfaceNumber) {
    var self = this;
    return rpc('claimInterface', {
      deviceId: self._deviceId,
      deviceKey: self._deviceKey,
      interfaceNumber: interfaceNumber | 0
    }).then(function(res) {
      if (res && res.device) applyDeviceSnapshot(self, res.device);
    });
  };

  USBDevice.prototype.releaseInterface = function(interfaceNumber) {
    var self = this;
    return rpc('releaseInterface', {
      deviceId: self._deviceId,
      deviceKey: self._deviceKey,
      interfaceNumber: interfaceNumber | 0
    }).then(function(res) {
      if (res && res.device) applyDeviceSnapshot(self, res.device);
    });
  };

  USBDevice.prototype.selectAlternateInterface = function(interfaceNumber, alternateSetting) {
    var self = this;
    return rpc('selectAlternateInterface', {
      deviceId: self._deviceId,
      deviceKey: self._deviceKey,
      interfaceNumber: interfaceNumber | 0,
      alternateSetting: alternateSetting | 0
    }).then(function(res) {
      if (res && res.device) applyDeviceSnapshot(self, res.device);
    });
  };

  USBDevice.prototype.controlTransferIn = function(setup, length) {
    var self = this;
    if (!setup || typeof setup !== 'object') {
      return Promise.reject(new TypeError('setup dictionary is required'));
    }
    return rpc('controlTransferIn', {
      deviceId: self._deviceId,
      deviceKey: self._deviceKey,
      requestType: String(setup.requestType || ''),
      recipient: String(setup.recipient || ''),
      request: setup.request | 0,
      value: setup.value | 0,
      index: setup.index | 0,
      length: length | 0
    }).then(function(res) {
      return new USBInTransferResult(res.status, fromBase64(res.data));
    });
  };

  USBDevice.prototype.controlTransferOut = function(setup, data) {
    var self = this;
    if (!setup || typeof setup !== 'object') {
      return Promise.reject(new TypeError('setup dictionary is required'));
    }
    var b64;
    try { b64 = toBase64(data); } catch (e) { return Promise.reject(e); }
    return rpc('controlTransferOut', {
      deviceId: self._deviceId,
      deviceKey: self._deviceKey,
      requestType: String(setup.requestType || ''),
      recipient: String(setup.recipient || ''),
      request: setup.request | 0,
      value: setup.value | 0,
      index: setup.index | 0,
      data: b64
    }).then(function(res) {
      return new USBOutTransferResult(res.status, res.bytesWritten);
    });
  };

  USBDevice.prototype.transferIn = function(endpointNumber, length) {
    var self = this;
    return rpc('transferIn', {
      deviceId: self._deviceId,
      deviceKey: self._deviceKey,
      endpointNumber: endpointNumber | 0,
      length: length | 0
    }).then(function(res) {
      return new USBInTransferResult(res.status, fromBase64(res.data));
    });
  };

  USBDevice.prototype.transferOut = function(endpointNumber, data) {
    var self = this;
    var b64;
    try { b64 = toBase64(data); } catch (e) { return Promise.reject(e); }
    return rpc('transferOut', {
      deviceId: self._deviceId,
      deviceKey: self._deviceKey,
      endpointNumber: endpointNumber | 0,
      data: b64
    }).then(function(res) {
      return new USBOutTransferResult(res.status, res.bytesWritten);
    });
  };

  USBDevice.prototype.clearHalt = function(direction, endpointNumber) {
    var self = this;
    return rpc('clearHalt', {
      deviceId: self._deviceId,
      deviceKey: self._deviceKey,
      direction: String(direction || ''),
      endpointNumber: endpointNumber | 0
    }).then(function() {});
  };

  USBDevice.prototype.reset = function() {
    var self = this;
    return rpc('reset', { deviceId: self._deviceId, deviceKey: self._deviceKey }).then(function(res) {
      if (res && res.device) applyDeviceSnapshot(self, res.device);
    });
  };

  function USB() {
    var target = new EventTarget();
    Object.setPrototypeOf(target, USB.prototype);
    target._onconnect = null;
    target._ondisconnect = null;
    return target;
  }
  USB.prototype = Object.create(EventTarget.prototype);
  USB.prototype.constructor = USB;

  USB.prototype.addEventListener = function(type, listener, options) {
    if (type === 'connect' || type === 'disconnect') scheduleInit();
    return EventTarget.prototype.addEventListener.apply(this, arguments);
  };

  Object.defineProperty(USB.prototype, 'onconnect', {
    get: function() { return this._onconnect; },
    set: function(fn) {
      if (this._onconnect) this.removeEventListener('connect', this._onconnect);
      this._onconnect = typeof fn === 'function' ? fn : null;
      if (this._onconnect) this.addEventListener('connect', this._onconnect);
    },
    configurable: true,
    enumerable: true
  });

  Object.defineProperty(USB.prototype, 'ondisconnect', {
    get: function() { return this._ondisconnect; },
    set: function(fn) {
      if (this._ondisconnect) this.removeEventListener('disconnect', this._ondisconnect);
      this._ondisconnect = typeof fn === 'function' ? fn : null;
      if (this._ondisconnect) this.addEventListener('disconnect', this._ondisconnect);
    },
    configurable: true,
    enumerable: true
  });

  USB.prototype.getDevices = function() {
    return rpc('getDevices', {}).then(function(res) {
      return (res.devices || []).map(upsertDevice);
    });
  };

  USB.prototype.requestDevice = function(options) {
    if (!options || !Array.isArray(options.filters)) {
      return Promise.reject(new TypeError("Failed to execute 'requestDevice' on 'USB': required member filters is undefined."));
    }
    var filters = options.filters.map(function(f) {
      if (!f || typeof f !== 'object') throw new TypeError('Invalid USBDeviceFilter');
      var out = {};
      if (f.vendorId !== undefined) out.vendorId = f.vendorId | 0;
      if (f.productId !== undefined) out.productId = f.productId | 0;
      if (f.classCode !== undefined) out.classCode = f.classCode | 0;
      if (f.subclassCode !== undefined) out.subclassCode = f.subclassCode | 0;
      if (f.protocolCode !== undefined) out.protocolCode = f.protocolCode | 0;
      if (f.serialNumber !== undefined) out.serialNumber = String(f.serialNumber);
      return out;
    });
    var exclusionFilters = Array.isArray(options.exclusionFilters) ? options.exclusionFilters.map(function(f) {
      var out = {};
      if (f && typeof f === 'object') {
        if (f.vendorId !== undefined) out.vendorId = f.vendorId | 0;
        if (f.productId !== undefined) out.productId = f.productId | 0;
        if (f.classCode !== undefined) out.classCode = f.classCode | 0;
        if (f.subclassCode !== undefined) out.subclassCode = f.subclassCode | 0;
        if (f.protocolCode !== undefined) out.protocolCode = f.protocolCode | 0;
        if (f.serialNumber !== undefined) out.serialNumber = String(f.serialNumber);
      }
      return out;
    }) : [];
    return rpc('requestDevice', { filters: filters, exclusionFilters: exclusionFilters }).then(function(res) {
      return upsertDevice(res.device);
    });
  };

  var usbInstance = new USB();

  ch.onmessage = function(e) {
    var msg;
    try { msg = JSON.parse(e.data); } catch (_) { return; }
    if (!msg) return;
    if (msg.type === 'event') {
      var dev = upsertDevice(msg.device);
      if (dev) {
        if (msg.event === 'disconnect') {
          dev.opened = false;
          if (dev.configuration) {
            dev.configuration.interfaces.forEach(function(i) { i.claimed = false; });
          }
        }
        usbInstance.dispatchEvent(new USBConnectionEvent(msg.event, { device: dev }));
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
    Object.defineProperty(navigator, 'usb', {
      value: usbInstance,
      configurable: true,
      enumerable: true
    });
  } catch (_) {
    try { navigator.usb = usbInstance; } catch (__) {}
  }

  window.USB = USB;
  window.USBDevice = USBDevice;
  window.USBConfiguration = USBConfiguration;
  window.USBInterface = USBInterface;
  window.USBAlternateInterface = USBAlternateInterface;
  window.USBEndpoint = USBEndpoint;
  window.USBInTransferResult = USBInTransferResult;
  window.USBOutTransferResult = USBOutTransferResult;
  window.USBIsochronousInTransferPacket = USBIsochronousInTransferPacket;
  window.USBIsochronousInTransferResult = USBIsochronousInTransferResult;
  window.USBIsochronousOutTransferPacket = USBIsochronousOutTransferPacket;
  window.USBIsochronousOutTransferResult = USBIsochronousOutTransferResult;
  window.USBConnectionEvent = USBConnectionEvent;
})();
""".trimIndent()
}
