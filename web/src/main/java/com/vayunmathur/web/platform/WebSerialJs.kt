package com.vayunmathur.web.platform

/**
 * Document-start JavaScript polyfill implementing the W3C Web Serial API (`navigator.serial`)
 * over the browser-verified `WebMessageListener` bridge (`window.__maWebSerial`).
 */
internal object WebSerialJs {

    const val CHANNEL_NAME = "__maWebSerial"

    val SCRIPT: String = """
(function() {
  if (window !== window.top) return;
  if (window.__maWebSerialInstalled) return;
  var ch = window.$CHANNEL_NAME;
  if (!ch || typeof ch.postMessage !== 'function') return;

  var proto = (location.protocol || '').toLowerCase();
  var host = (location.hostname || '').toLowerCase();
  var isLoopback = host === 'localhost' || host === '127.0.0.1' || host === '[::1]' || host === '::1' || host.endsWith('.localhost');
  var secure = window.isSecureContext === true || proto === 'https:' || (proto === 'http:' && isLoopback);
  if (!secure) return;
  window.__maWebSerialInstalled = true;

  var nextId = 1;
  var pending = new Map();
  var portCache = new Map();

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
    if (data instanceof Uint8Array) bytes = data;
    else if (data instanceof ArrayBuffer) bytes = new Uint8Array(data);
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

  function fromBase64(b64) {
    if (!b64) return new Uint8Array(0);
    var bin = atob(b64);
    var len = bin.length;
    var bytes = new Uint8Array(len);
    for (var i = 0; i < len; i++) bytes[i] = bin.charCodeAt(i);
    return bytes;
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

  function SerialPort(info) {
    var target = new EventTarget();
    Object.setPrototypeOf(target, SerialPort.prototype);
    target._deviceId = info.deviceId | 0;
    target._deviceKey = String(info.deviceKey || '');
    target._usbVendorId = info.usbVendorId | 0;
    target._usbProductId = info.usbProductId | 0;
    target._opened = false;
    target._readableController = null;
    target.readable = null;
    target.writable = null;
    target._onconnect = null;
    target._ondisconnect = null;
    target.connected = true;
    return target;
  }
  SerialPort.prototype = Object.create(EventTarget.prototype);
  SerialPort.prototype.constructor = SerialPort;

  ['connect', 'disconnect'].forEach(function(evName) {
    Object.defineProperty(SerialPort.prototype, 'on' + evName, {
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

  SerialPort.prototype.getInfo = function() {
    return {
      usbVendorId: this._usbVendorId,
      usbProductId: this._usbProductId
    };
  };

  SerialPort.prototype.open = function(options) {
    var self = this;
    if (!options || typeof options.baudRate !== 'number' || options.baudRate <= 0) {
      return Promise.reject(new TypeError('baudRate is required and must be positive'));
    }
    var opts = {
      baudRate: options.baudRate | 0,
      dataBits: options.dataBits !== undefined ? (options.dataBits | 0) : 8,
      stopBits: options.stopBits !== undefined ? (options.stopBits | 0) : 1,
      parity: options.parity !== undefined ? String(options.parity) : 'none',
      bufferSize: options.bufferSize !== undefined ? (options.bufferSize | 0) : 255,
      flowControl: options.flowControl !== undefined ? String(options.flowControl) : 'none'
    };
    return rpc('open', {
      deviceId: self._deviceId,
      deviceKey: self._deviceKey,
      options: opts
    }).then(function() {
      self._opened = true;
      self.readable = new ReadableStream({
        start: function(controller) {
          self._readableController = controller;
        },
        cancel: function() {
          self._readableController = null;
        }
      });
      self.writable = new WritableStream({
        write: function(chunk) {
          var b64 = toBase64(chunk);
          return rpc('write', {
            deviceId: self._deviceId,
            deviceKey: self._deviceKey,
            data: b64
          }).then(function() {});
        }
      });
    });
  };

  SerialPort.prototype.close = function() {
    var self = this;
    if (self._readableController) {
      try { self._readableController.close(); } catch (_) {}
      self._readableController = null;
    }
    self.readable = null;
    self.writable = null;
    self._opened = false;
    return rpc('close', { deviceId: self._deviceId, deviceKey: self._deviceKey }).then(function() {});
  };

  SerialPort.prototype.forget = function() {
    var self = this;
    if (self._readableController) {
      try { self._readableController.close(); } catch (_) {}
      self._readableController = null;
    }
    self.readable = null;
    self.writable = null;
    self._opened = false;
    return rpc('forget', { deviceId: self._deviceId, deviceKey: self._deviceKey }).then(function() {
      portCache.delete(self._deviceKey);
    });
  };

  SerialPort.prototype.setSignals = function(signals) {
    var self = this;
    var s = signals || {};
    var payload = { deviceId: self._deviceId, deviceKey: self._deviceKey };
    if (s.dataTerminalReady !== undefined) payload.dataTerminalReady = Boolean(s.dataTerminalReady);
    if (s.requestToSend !== undefined) payload.requestToSend = Boolean(s.requestToSend);
    if (s.break !== undefined) payload.breakSignal = Boolean(s.break);
    return rpc('setSignals', payload).then(function() {});
  };

  SerialPort.prototype.getSignals = function() {
    var self = this;
    return rpc('getSignals', { deviceId: self._deviceId, deviceKey: self._deviceKey }).then(function(res) {
      var sig = (res && res.signals) || {};
      return {
        dataCarrierDetect: Boolean(sig.dataCarrierDetect),
        clearToSend: Boolean(sig.clearToSend),
        ringIndicator: Boolean(sig.ringIndicator),
        dataSetReady: Boolean(sig.dataSetReady)
      };
    });
  };

  function upsertPort(info) {
    if (!info) return null;
    var key = String(info.deviceKey || info.deviceId);
    var existing = portCache.get(key);
    if (existing) {
      existing._deviceId = info.deviceId | 0;
      existing._usbVendorId = info.usbVendorId | 0;
      existing._usbProductId = info.usbProductId | 0;
      existing.connected = true;
      return existing;
    }
    var created = new SerialPort(info);
    portCache.set(key, created);
    return created;
  }

  function Serial() {
    var target = new EventTarget();
    Object.setPrototypeOf(target, Serial.prototype);
    target._onconnect = null;
    target._ondisconnect = null;
    return target;
  }
  Serial.prototype = Object.create(EventTarget.prototype);
  Serial.prototype.constructor = Serial;

  Serial.prototype.addEventListener = function(type, listener, options) {
    if (type === 'connect' || type === 'disconnect') scheduleInit();
    return EventTarget.prototype.addEventListener.apply(this, arguments);
  };

  ['connect', 'disconnect'].forEach(function(evName) {
    Object.defineProperty(Serial.prototype, 'on' + evName, {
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

  Serial.prototype.getPorts = function() {
    return rpc('getPorts', {}).then(function(res) {
      return (res.ports || []).map(upsertPort);
    });
  };

  Serial.prototype.requestPort = function(options) {
    var filters = [];
    if (options && Array.isArray(options.filters)) {
      filters = options.filters.map(function(f) {
        if (!f || typeof f !== 'object') throw new TypeError('Invalid SerialPortFilter');
        var out = {};
        if (f.usbVendorId !== undefined) out.usbVendorId = f.usbVendorId | 0;
        if (f.usbProductId !== undefined) out.usbProductId = f.usbProductId | 0;
        return out;
      });
    }
    return rpc('requestPort', { filters: filters }).then(function(res) {
      return upsertPort(res.port);
    });
  };

  var serialInstance = new Serial();

  ch.onmessage = function(e) {
    var msg;
    try { msg = JSON.parse(e.data); } catch (_) { return; }
    if (!msg) return;
    if (msg.type === 'data') {
      var p = portCache.get(String(msg.deviceKey || ''));
      if (p && p._readableController && msg.data) {
        try { p._readableController.enqueue(fromBase64(msg.data)); } catch (_) {}
      }
      return;
    }
    if (msg.type === 'event') {
      var port = upsertPort(msg.port);
      if (port) {
        if (msg.event === 'disconnect') {
          port.connected = false;
          port._opened = false;
          if (port._readableController) {
            try { port._readableController.error(new DOMException('The device has been lost.', 'NetworkError')); } catch (_) {}
            port._readableController = null;
          }
          port.readable = null;
          port.writable = null;
        }
        var ev = new Event(msg.event);
        Object.defineProperty(ev, 'target', { value: port, configurable: true });
        serialInstance.dispatchEvent(ev);
        port.dispatchEvent(new Event(msg.event));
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
    Object.defineProperty(navigator, 'serial', {
      value: serialInstance,
      configurable: true,
      enumerable: true
    });
  } catch (_) {
    try { navigator.serial = serialInstance; } catch (__) {}
  }

  window.Serial = Serial;
  window.SerialPort = SerialPort;
})();
""".trimIndent()
}
