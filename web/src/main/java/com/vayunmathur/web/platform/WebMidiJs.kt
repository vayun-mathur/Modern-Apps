package com.vayunmathur.web.platform

/**
 * Document-start JavaScript polyfill implementing the W3C Web MIDI API (`navigator.requestMIDIAccess`)
 * over the browser-verified `WebMessageListener` bridge (`window.__maWebMidi`).
 */
internal object WebMidiJs {

    const val CHANNEL_NAME = "__maWebMidi"

    val SCRIPT: String = """
(function() {
  if (window !== window.top) return;
  if (window.__maWebMidiInstalled) return;
  var ch = window.$CHANNEL_NAME;
  if (!ch || typeof ch.postMessage !== 'function') return;

  var proto = (location.protocol || '').toLowerCase();
  var host = (location.hostname || '').toLowerCase();
  var isLoopback = host === 'localhost' || host === '127.0.0.1' || host === '[::1]' || host === '::1' || host.endsWith('.localhost');
  var secure = window.isSecureContext === true || proto === 'https:' || (proto === 'http:' && isLoopback);
  if (!secure) return;
  window.__maWebMidiInstalled = true;

  var nextId = 1;
  var pending = new Map();
  var activeAccesses = new Set();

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

  function bytesToBase64(data) {
    var bytes;
    if (data instanceof Uint8Array) bytes = data;
    else if (Array.isArray(data)) bytes = new Uint8Array(data);
    else if (data instanceof ArrayBuffer) bytes = new Uint8Array(data);
    else if (ArrayBuffer.isView(data)) bytes = new Uint8Array(data.buffer, data.byteOffset, data.byteLength);
    else throw new TypeError('MIDI data must be a sequence of bytes');
    var len = bytes.length;
    if (len === 0) return '';
    var parts = [];
    for (var i = 0; i < len; i++) parts.push(String.fromCharCode(bytes[i] & 0xFF));
    return btoa(parts.join(''));
  }

  function fromBase64Bytes(b64) {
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

  function MIDIConnectionEvent(type, init) {
    var ev = new Event(type, init);
    Object.setPrototypeOf(ev, MIDIConnectionEvent.prototype);
    ev.port = (init && init.port) || null;
    return ev;
  }
  MIDIConnectionEvent.prototype = Object.create(Event.prototype);
  MIDIConnectionEvent.prototype.constructor = MIDIConnectionEvent;

  function MIDIMessageEvent(type, init) {
    var ev = new Event(type, init);
    Object.setPrototypeOf(ev, MIDIMessageEvent.prototype);
    ev.data = (init && init.data) || new Uint8Array(0);
    return ev;
  }
  MIDIMessageEvent.prototype = Object.create(Event.prototype);
  MIDIMessageEvent.prototype.constructor = MIDIMessageEvent;

  function MIDIPort(info) {
    var target = new EventTarget();
    Object.setPrototypeOf(target, MIDIPort.prototype);
    target.id = String(info.id || '');
    target.manufacturer = String(info.manufacturer || '');
    target.name = String(info.name || '');
    target.version = String(info.version || '');
    target.type = String(info.type || 'input');
    target.state = String(info.state || 'connected');
    target.connection = String(info.connection || 'closed');
    target._onstatechange = null;
    return target;
  }
  MIDIPort.prototype = Object.create(EventTarget.prototype);
  MIDIPort.prototype.constructor = MIDIPort;

  Object.defineProperty(MIDIPort.prototype, 'onstatechange', {
    get: function() { return this._onstatechange; },
    set: function(fn) {
      if (this._onstatechange) this.removeEventListener('statechange', this._onstatechange);
      this._onstatechange = typeof fn === 'function' ? fn : null;
      if (this._onstatechange) this.addEventListener('statechange', this._onstatechange);
    },
    configurable: true,
    enumerable: true
  });

  MIDIPort.prototype.open = function() {
    var self = this;
    return rpc('openPort', { portId: self.id }).then(function(res) {
      self.connection = (res && res.port && res.port.connection) || 'open';
      return self;
    });
  };

  MIDIPort.prototype.close = function() {
    var self = this;
    return rpc('closePort', { portId: self.id }).then(function() {
      self.connection = 'closed';
      return self;
    });
  };

  function MIDIInput(info) {
    var port = new MIDIPort(info);
    Object.setPrototypeOf(port, MIDIInput.prototype);
    port._onmidimessage = null;
    return port;
  }
  MIDIInput.prototype = Object.create(MIDIPort.prototype);
  MIDIInput.prototype.constructor = MIDIInput;

  Object.defineProperty(MIDIInput.prototype, 'onmidimessage', {
    get: function() { return this._onmidimessage; },
    set: function(fn) {
      if (this._onmidimessage) this.removeEventListener('midimessage', this._onmidimessage);
      this._onmidimessage = typeof fn === 'function' ? fn : null;
      if (this._onmidimessage) {
        this.addEventListener('midimessage', this._onmidimessage);
        // W3C Web MIDI §6.1: setting onmidimessage implicitly opens the input port.
        if (this.connection === 'closed') this.open().catch(function() {});
      }
    },
    configurable: true,
    enumerable: true
  });

  function MIDIOutput(info, sysexEnabled) {
    var port = new MIDIPort(info);
    Object.setPrototypeOf(port, MIDIOutput.prototype);
    port._sysexEnabled = Boolean(sysexEnabled);
    return port;
  }
  MIDIOutput.prototype = Object.create(MIDIPort.prototype);
  MIDIOutput.prototype.constructor = MIDIOutput;

  MIDIOutput.prototype.send = function(data, timestamp) {
    var self = this;
    var b64 = bytesToBase64(data);
    var ts = typeof timestamp === 'number' && isFinite(timestamp) ? timestamp : 0;
    rpc('send', {
      portId: self.id,
      data: b64,
      timestamp: ts,
      sysex: self._sysexEnabled
    }).catch(function() {});
  };

  MIDIOutput.prototype.clear = function() {};

  function MIDIAccess(res, sysexEnabled) {
    var target = new EventTarget();
    Object.setPrototypeOf(target, MIDIAccess.prototype);
    target.sysexEnabled = Boolean(sysexEnabled);
    target.inputs = new Map();
    target.outputs = new Map();
    target._onstatechange = null;
    (res.inputs || []).forEach(function(info) {
      target.inputs.set(info.id, new MIDIInput(info));
    });
    (res.outputs || []).forEach(function(info) {
      target.outputs.set(info.id, new MIDIOutput(info, target.sysexEnabled));
    });
    activeAccesses.add(target);
    return target;
  }
  MIDIAccess.prototype = Object.create(EventTarget.prototype);
  MIDIAccess.prototype.constructor = MIDIAccess;

  MIDIAccess.prototype.addEventListener = function(type, listener, options) {
    if (type === 'statechange') scheduleInit();
    return EventTarget.prototype.addEventListener.apply(this, arguments);
  };

  Object.defineProperty(MIDIAccess.prototype, 'onstatechange', {
    get: function() { return this._onstatechange; },
    set: function(fn) {
      if (this._onstatechange) this.removeEventListener('statechange', this._onstatechange);
      this._onstatechange = typeof fn === 'function' ? fn : null;
      if (this._onstatechange) this.addEventListener('statechange', this._onstatechange);
    },
    configurable: true,
    enumerable: true
  });

  function updatePort(access, info) {
    var map = info.type === 'output' ? access.outputs : access.inputs;
    var existing = map.get(info.id);
    if (existing) {
      existing.state = String(info.state || existing.state);
      existing.connection = String(info.connection || existing.connection);
      if (existing.state === 'disconnected') map.delete(info.id);
      return existing;
    }
    var port = info.type === 'output' ? new MIDIOutput(info, access.sysexEnabled) : new MIDIInput(info);
    if (port.state === 'connected') map.set(port.id, port);
    return port;
  }

  ch.onmessage = function(e) {
    var msg;
    try { msg = JSON.parse(e.data); } catch (_) { return; }
    if (!msg) return;
    if (msg.type === 'midimessage') {
      var bytes = fromBase64Bytes(msg.data);
      activeAccesses.forEach(function(access) {
        var port = access.inputs.get(String(msg.portId || ''));
        if (port) {
          port.dispatchEvent(new MIDIMessageEvent('midimessage', { data: bytes }));
        }
      });
      return;
    }
    if (msg.type === 'statechange' && msg.port) {
      activeAccesses.forEach(function(access) {
        var port = updatePort(access, msg.port);
        var ev = new MIDIConnectionEvent('statechange', { port: port });
        port.dispatchEvent(ev);
        access.dispatchEvent(new MIDIConnectionEvent('statechange', { port: port }));
      });
      return;
    }
    var entry = pending.get(msg.id);
    if (!entry) return;
    pending.delete(msg.id);
    if (msg.error) entry.reject(makeError(msg.error));
    else entry.resolve(msg.result || {});
  };

  var requestMIDIAccess = function(options) {
    var sysex = Boolean(options && options.sysex);
    return rpc('requestMIDIAccess', { sysex: sysex }).then(function(res) {
      return new MIDIAccess(res || {}, Boolean(res && res.sysexEnabled));
    });
  };

  try {
    Object.defineProperty(navigator, 'requestMIDIAccess', {
      value: requestMIDIAccess,
      configurable: true,
      enumerable: true
    });
  } catch (_) {
    try { navigator.requestMIDIAccess = requestMIDIAccess; } catch (__) {}
  }

  window.MIDIAccess = MIDIAccess;
  window.MIDIPort = MIDIPort;
  window.MIDIInput = MIDIInput;
  window.MIDIOutput = MIDIOutput;
  window.MIDIConnectionEvent = MIDIConnectionEvent;
  window.MIDIMessageEvent = MIDIMessageEvent;
})();
""".trimIndent()
}
