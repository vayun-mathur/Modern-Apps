package com.vayunmathur.web.platform

/**
 * Document-start JavaScript polyfill implementing the W3C Web Bluetooth API (`navigator.bluetooth`)
 * over the browser-verified `WebMessageListener` bridge (`window.__maWebBluetooth`).
 */
internal object WebBluetoothJs {

    const val CHANNEL_NAME = "__maWebBluetooth"

    val SCRIPT: String = """
(function() {
  if (window.__maWebBluetoothInstalled) return;
  var ch = window.$CHANNEL_NAME;
  if (!ch || typeof ch.postMessage !== 'function') return;

  var proto = (location.protocol || '').toLowerCase();
  var host = (location.hostname || '').toLowerCase();
  var isLoopback = host === 'localhost' || host === '127.0.0.1' || host === '[::1]' || host === '::1' || host.endsWith('.localhost');
  var secure = window.isSecureContext === true || proto === 'https:' || (proto === 'http:' && isLoopback);
  if (!secure) return;
  window.__maWebBluetoothInstalled = true;

  var nextId = 1;
  var pending = new Map();
  var deviceCache = new Map();
  var characteristicCache = new Map();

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

  function rpc(op, payload) {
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

  function charCacheKey(deviceId, serviceUuid, charUuid) {
    return deviceId + '|' + serviceUuid + '|' + charUuid;
  }

  function BluetoothCharacteristicProperties(p) {
    var src = p || {};
    this.broadcast = Boolean(src.broadcast);
    this.read = Boolean(src.read);
    this.writeWithoutResponse = Boolean(src.writeWithoutResponse);
    this.write = Boolean(src.write);
    this.notify = Boolean(src.notify);
    this.indicate = Boolean(src.indicate);
    this.authenticatedSignedWrites = Boolean(src.authenticatedSignedWrites);
    this.reliableWrite = Boolean(src.reliableWrite);
    this.writableAuxiliaries = Boolean(src.writableAuxiliaries);
  }

  function BluetoothRemoteGATTCharacteristic(service, info) {
    var target = new EventTarget();
    Object.setPrototypeOf(target, BluetoothRemoteGATTCharacteristic.prototype);
    target.service = service;
    target.uuid = String(info.uuid || '');
    target.properties = new BluetoothCharacteristicProperties(info.properties);
    target.value = null;
    target._oncharacteristicvaluechanged = null;
    return target;
  }
  BluetoothRemoteGATTCharacteristic.prototype = Object.create(EventTarget.prototype);
  BluetoothRemoteGATTCharacteristic.prototype.constructor = BluetoothRemoteGATTCharacteristic;

  Object.defineProperty(BluetoothRemoteGATTCharacteristic.prototype, 'oncharacteristicvaluechanged', {
    get: function() { return this._oncharacteristicvaluechanged; },
    set: function(fn) {
      if (this._oncharacteristicvaluechanged) {
        this.removeEventListener('characteristicvaluechanged', this._oncharacteristicvaluechanged);
      }
      this._oncharacteristicvaluechanged = typeof fn === 'function' ? fn : null;
      if (this._oncharacteristicvaluechanged) {
        this.addEventListener('characteristicvaluechanged', this._oncharacteristicvaluechanged);
      }
    },
    configurable: true,
    enumerable: true
  });

  BluetoothRemoteGATTCharacteristic.prototype.readValue = function() {
    var self = this;
    return rpc('readCharacteristic', {
      deviceId: self.service.device.id,
      serviceUuid: self.service.uuid,
      characteristicUuid: self.uuid
    }).then(function(res) {
      self.value = fromBase64DataView(res && res.data);
      return self.value;
    });
  };

  BluetoothRemoteGATTCharacteristic.prototype.writeValueWithResponse = function(value) {
    var self = this;
    var b64;
    try { b64 = toBase64(value); } catch (e) { return Promise.reject(e); }
    return rpc('writeCharacteristic', {
      deviceId: self.service.device.id,
      serviceUuid: self.service.uuid,
      characteristicUuid: self.uuid,
      data: b64,
      withResponse: true
    }).then(function() {});
  };

  BluetoothRemoteGATTCharacteristic.prototype.writeValueWithoutResponse = function(value) {
    var self = this;
    var b64;
    try { b64 = toBase64(value); } catch (e) { return Promise.reject(e); }
    return rpc('writeCharacteristic', {
      deviceId: self.service.device.id,
      serviceUuid: self.service.uuid,
      characteristicUuid: self.uuid,
      data: b64,
      withResponse: false
    }).then(function() {});
  };

  BluetoothRemoteGATTCharacteristic.prototype.writeValue = function(value) {
    return this.properties.writeWithoutResponse && !this.properties.write
      ? this.writeValueWithoutResponse(value)
      : this.writeValueWithResponse(value);
  };

  BluetoothRemoteGATTCharacteristic.prototype.startNotifications = function() {
    var self = this;
    return rpc('startNotifications', {
      deviceId: self.service.device.id,
      serviceUuid: self.service.uuid,
      characteristicUuid: self.uuid
    }).then(function() { return self; });
  };

  BluetoothRemoteGATTCharacteristic.prototype.stopNotifications = function() {
    var self = this;
    return rpc('stopNotifications', {
      deviceId: self.service.device.id,
      serviceUuid: self.service.uuid,
      characteristicUuid: self.uuid
    }).then(function() { return self; });
  };

  function BluetoothRemoteGATTService(device, info) {
    var target = new EventTarget();
    Object.setPrototypeOf(target, BluetoothRemoteGATTService.prototype);
    target.device = device;
    target.uuid = String(info.uuid || '');
    target.isPrimary = info.isPrimary !== false;
    return target;
  }
  BluetoothRemoteGATTService.prototype = Object.create(EventTarget.prototype);
  BluetoothRemoteGATTService.prototype.constructor = BluetoothRemoteGATTService;

  function upsertCharacteristic(service, info) {
    var key = charCacheKey(service.device.id, service.uuid, info.uuid);
    var existing = characteristicCache.get(key);
    if (existing) {
      existing.properties = new BluetoothCharacteristicProperties(info.properties);
      return existing;
    }
    var created = new BluetoothRemoteGATTCharacteristic(service, info);
    characteristicCache.set(key, created);
    return created;
  }

  BluetoothRemoteGATTService.prototype.getCharacteristic = function(uuid) {
    var self = this;
    return rpc('getCharacteristic', {
      deviceId: self.device.id,
      serviceUuid: self.uuid,
      characteristicUuid: String(uuid)
    }).then(function(res) {
      return upsertCharacteristic(self, res.characteristic);
    });
  };

  BluetoothRemoteGATTService.prototype.getCharacteristics = function(uuid) {
    var self = this;
    var payload = { deviceId: self.device.id, serviceUuid: self.uuid };
    if (uuid !== undefined) payload.characteristicUuid = String(uuid);
    return rpc('getCharacteristics', payload).then(function(res) {
      return (res.characteristics || []).map(function(c) { return upsertCharacteristic(self, c); });
    });
  };

  function BluetoothRemoteGATTServer(device) {
    this.device = device;
    this.connected = false;
  }

  BluetoothRemoteGATTServer.prototype.connect = function() {
    var self = this;
    return rpc('connect', { deviceId: self.device.id }).then(function() {
      self.connected = true;
      return self;
    });
  };

  BluetoothRemoteGATTServer.prototype.disconnect = function() {
    var self = this;
    self.connected = false;
    rpc('disconnect', { deviceId: self.device.id }).catch(function() {});
  };

  BluetoothRemoteGATTServer.prototype.getPrimaryService = function(uuid) {
    var self = this;
    return rpc('getPrimaryService', {
      deviceId: self.device.id,
      serviceUuid: String(uuid)
    }).then(function(res) {
      return new BluetoothRemoteGATTService(self.device, res.service);
    });
  };

  BluetoothRemoteGATTServer.prototype.getPrimaryServices = function(uuid) {
    var self = this;
    var payload = { deviceId: self.device.id };
    if (uuid !== undefined) payload.serviceUuid = String(uuid);
    return rpc('getPrimaryServices', payload).then(function(res) {
      return (res.services || []).map(function(s) { return new BluetoothRemoteGATTService(self.device, s); });
    });
  };

  function BluetoothDevice(info) {
    var target = new EventTarget();
    Object.setPrototypeOf(target, BluetoothDevice.prototype);
    target.id = String(info.id || '');
    target.name = info.name == null ? null : String(info.name);
    target.gatt = new BluetoothRemoteGATTServer(target);
    target._ongattserverdisconnected = null;
    return target;
  }
  BluetoothDevice.prototype = Object.create(EventTarget.prototype);
  BluetoothDevice.prototype.constructor = BluetoothDevice;

  Object.defineProperty(BluetoothDevice.prototype, 'ongattserverdisconnected', {
    get: function() { return this._ongattserverdisconnected; },
    set: function(fn) {
      if (this._ongattserverdisconnected) {
        this.removeEventListener('gattserverdisconnected', this._ongattserverdisconnected);
      }
      this._ongattserverdisconnected = typeof fn === 'function' ? fn : null;
      if (this._ongattserverdisconnected) {
        this.addEventListener('gattserverdisconnected', this._ongattserverdisconnected);
      }
    },
    configurable: true,
    enumerable: true
  });

  BluetoothDevice.prototype.forget = function() {
    var self = this;
    self.gatt.connected = false;
    return rpc('forget', { deviceId: self.id }).then(function() {
      deviceCache.delete(self.id);
    });
  };

  function upsertDevice(info) {
    if (!info) return null;
    var id = String(info.id || '');
    var existing = deviceCache.get(id);
    if (existing) {
      if (info.name != null) existing.name = String(info.name);
      return existing;
    }
    var created = new BluetoothDevice(info);
    deviceCache.set(id, created);
    return created;
  }

  function Bluetooth() {
    var target = new EventTarget();
    Object.setPrototypeOf(target, Bluetooth.prototype);
    return target;
  }
  Bluetooth.prototype = Object.create(EventTarget.prototype);
  Bluetooth.prototype.constructor = Bluetooth;

  Bluetooth.prototype.getAvailability = function() {
    return rpc('getAvailability', {}).then(function(res) {
      return Boolean(res && res.available);
    });
  };

  Bluetooth.prototype.getDevices = function() {
    return rpc('getDevices', {}).then(function(res) {
      return (res.devices || []).map(upsertDevice);
    });
  };

  Bluetooth.prototype.requestDevice = function(options) {
    if (!options || typeof options !== 'object') {
      return Promise.reject(new TypeError('options dictionary is required'));
    }
    var acceptAll = Boolean(options.acceptAllDevices);
    var hasFilters = Array.isArray(options.filters) && options.filters.length > 0;
    if (acceptAll && hasFilters) {
      return Promise.reject(new TypeError('Cannot specify both filters and acceptAllDevices'));
    }
    if (!acceptAll && !hasFilters) {
      return Promise.reject(new TypeError('Either filters or acceptAllDevices: true must be specified'));
    }
    var filters = hasFilters ? options.filters.map(function(f) {
      if (!f || typeof f !== 'object') throw new TypeError('Invalid BluetoothLEScanFilter');
      var out = {};
      if (Array.isArray(f.services)) out.services = f.services.map(String);
      if (f.name !== undefined) out.name = String(f.name);
      if (f.namePrefix !== undefined) out.namePrefix = String(f.namePrefix);
      if (Array.isArray(f.manufacturerData)) {
        out.manufacturerIds = f.manufacturerData
          .filter(function(m) { return m && typeof m.companyIdentifier === 'number'; })
          .map(function(m) { return m.companyIdentifier | 0; });
      }
      return out;
    }) : [];
    var optionalServices = Array.isArray(options.optionalServices)
      ? options.optionalServices.map(String)
      : [];
    return rpc('requestDevice', {
      filters: filters,
      optionalServices: optionalServices,
      acceptAllDevices: acceptAll
    }).then(function(res) {
      return upsertDevice(res.device);
    });
  };

  var btInstance = new Bluetooth();

  ch.onmessage = function(e) {
    var msg;
    try { msg = JSON.parse(e.data); } catch (_) { return; }
    if (!msg) return;
    if (msg.type === 'disconnected') {
      var dev = deviceCache.get(String(msg.deviceId || ''));
      if (dev) {
        dev.gatt.connected = false;
        dev.dispatchEvent(new Event('gattserverdisconnected'));
      }
      return;
    }
    if (msg.type === 'characteristicvaluechanged') {
      var key = charCacheKey(String(msg.deviceId || ''), String(msg.serviceUuid || ''), String(msg.characteristicUuid || ''));
      var chObj = characteristicCache.get(key);
      if (chObj) {
        chObj.value = fromBase64DataView(msg.data);
        chObj.dispatchEvent(new Event('characteristicvaluechanged'));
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
    Object.defineProperty(navigator, 'bluetooth', {
      value: btInstance,
      configurable: true,
      enumerable: true
    });
  } catch (_) {
    try { navigator.bluetooth = btInstance; } catch (__) {}
  }

  window.Bluetooth = Bluetooth;
  window.BluetoothDevice = BluetoothDevice;
  window.BluetoothRemoteGATTServer = BluetoothRemoteGATTServer;
  window.BluetoothRemoteGATTService = BluetoothRemoteGATTService;
  window.BluetoothRemoteGATTCharacteristic = BluetoothRemoteGATTCharacteristic;
  window.BluetoothCharacteristicProperties = BluetoothCharacteristicProperties;

  try { ch.postMessage(JSON.stringify({ id: 0, op: 'init' })); } catch (_) {}
})();
""".trimIndent()
}
