package com.vayunmathur.web.platform

/**
 * Document-start JavaScript polyfill implementing the W3C Web NFC API (`window.NDEFReader`)
 * over the browser-verified `WebMessageListener` bridge (`window.__maWebNfc`).
 */
internal object WebNfcJs {

    const val CHANNEL_NAME = "__maWebNfc"

    val SCRIPT: String = """
(function() {
  if (window.__maWebNfcInstalled) return;
  var ch = window.$CHANNEL_NAME;
  if (!ch || typeof ch.postMessage !== 'function') return;

  var proto = (location.protocol || '').toLowerCase();
  var host = (location.hostname || '').toLowerCase();
  var isLoopback = host === 'localhost' || host === '127.0.0.1' || host === '[::1]' || host === '::1' || host.endsWith('.localhost');
  var secure = window.isSecureContext === true || proto === 'https:' || (proto === 'http:' && isLoopback);
  if (!secure) return;
  window.__maWebNfcInstalled = true;

  var nextId = 1;
  var pending = new Map();
  var activeReaders = new Set();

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
    if (typeof data === 'string') {
      bytes = new TextEncoder().encode(data);
    } else if (data instanceof ArrayBuffer) {
      bytes = new Uint8Array(data);
    } else if (ArrayBuffer.isView(data)) {
      bytes = new Uint8Array(data.buffer, data.byteOffset, data.byteLength);
    } else {
      throw new TypeError('Expected string or BufferSource');
    }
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

  function NDEFRecord(init) {
    var r = init || {};
    this.recordType = String(r.recordType || 'unknown');
    this.mediaType = r.mediaType == null ? null : String(r.mediaType);
    this.id = r.id == null ? null : String(r.id);
    this.encoding = r.encoding == null ? null : String(r.encoding);
    this.lang = r.lang == null ? null : String(r.lang);
    if (r.dataBase64 !== undefined) {
      this.data = r.dataBase64 === null ? null : fromBase64DataView(r.dataBase64);
    } else if (r.data !== undefined) {
      this.data = fromBase64DataView(toBase64(r.data));
    } else {
      this.data = null;
    }
  }

  NDEFRecord.prototype.toRecords = function() {
    return [];
  };

  function NDEFMessage(init) {
    var recs = (init && Array.isArray(init.records)) ? init.records : [];
    this.records = recs.map(function(r) {
      return r instanceof NDEFRecord ? r : new NDEFRecord(r);
    });
  }

  function NDEFReadingEvent(type, init) {
    var ev = new Event(type, init);
    Object.setPrototypeOf(ev, NDEFReadingEvent.prototype);
    ev.serialNumber = (init && init.serialNumber != null) ? String(init.serialNumber) : '';
    ev.message = (init && init.message instanceof NDEFMessage)
      ? init.message
      : new NDEFMessage(init && init.message);
    return ev;
  }
  NDEFReadingEvent.prototype = Object.create(Event.prototype);
  NDEFReadingEvent.prototype.constructor = NDEFReadingEvent;

  function normalizeWriteMessage(message) {
    if (typeof message === 'string') {
      return { records: [{ recordType: 'text', dataBase64: toBase64(message), encoding: 'utf-8', lang: 'en' }] };
    }
    if (message instanceof ArrayBuffer || ArrayBuffer.isView(message)) {
      return { records: [{ recordType: 'mime', mediaType: 'application/octet-stream', dataBase64: toBase64(message) }] };
    }
    if (message && Array.isArray(message.records)) {
      return {
        records: message.records.map(function(r) {
          var out = { recordType: String(r.recordType || 'unknown') };
          if (r.mediaType != null) out.mediaType = String(r.mediaType);
          if (r.id != null) out.id = String(r.id);
          if (r.encoding != null) out.encoding = String(r.encoding);
          if (r.lang != null) out.lang = String(r.lang);
          if (r.data !== undefined && r.data !== null) out.dataBase64 = toBase64(r.data);
          return out;
        })
      };
    }
    throw new TypeError('Invalid NDEFMessageSource');
  }

  function NDEFReader() {
    var target = new EventTarget();
    Object.setPrototypeOf(target, NDEFReader.prototype);
    target._onreading = null;
    target._onreadingerror = null;
    return target;
  }
  NDEFReader.prototype = Object.create(EventTarget.prototype);
  NDEFReader.prototype.constructor = NDEFReader;

  ['reading', 'readingerror'].forEach(function(evName) {
    Object.defineProperty(NDEFReader.prototype, 'on' + evName, {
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

  NDEFReader.prototype.scan = function(options) {
    var self = this;
    var signal = options && options.signal;
    if (signal && signal.aborted) {
      return Promise.reject(new DOMException('The NFC operation was aborted.', 'AbortError'));
    }
    return rpc('scan', {}).then(function() {
      activeReaders.add(self);
      if (signal && typeof signal.addEventListener === 'function') {
        signal.addEventListener('abort', function() {
          activeReaders.delete(self);
          if (activeReaders.size === 0) {
            rpc('stopScan', {}).catch(function() {});
          }
        }, { once: true });
      }
    });
  };

  NDEFReader.prototype.write = function(message, options) {
    var signal = options && options.signal;
    if (signal && signal.aborted) {
      return Promise.reject(new DOMException('The NFC operation was aborted.', 'AbortError'));
    }
    var normalized;
    try { normalized = normalizeWriteMessage(message); } catch (e) { return Promise.reject(e); }
    var overwrite = !options || options.overwrite !== false;
    var p = rpc('write', { message: normalized, overwrite: overwrite }).then(function() {});
    if (signal && typeof signal.addEventListener === 'function') {
      signal.addEventListener('abort', function() {
        rpc('abortWrite', {}).catch(function() {});
      }, { once: true });
    }
    return p;
  };

  NDEFReader.prototype.makeReadOnly = function(options) {
    var signal = options && options.signal;
    if (signal && signal.aborted) {
      return Promise.reject(new DOMException('The NFC operation was aborted.', 'AbortError'));
    }
    var p = rpc('makeReadOnly', {}).then(function() {});
    if (signal && typeof signal.addEventListener === 'function') {
      signal.addEventListener('abort', function() {
        rpc('abortWrite', {}).catch(function() {});
      }, { once: true });
    }
    return p;
  };

  ch.onmessage = function(e) {
    var msg;
    try { msg = JSON.parse(e.data); } catch (_) { return; }
    if (!msg) return;
    if (msg.type === 'reading') {
      activeReaders.forEach(function(reader) {
        reader.dispatchEvent(new NDEFReadingEvent('reading', {
          serialNumber: msg.serialNumber || '',
          message: new NDEFMessage(msg.message)
        }));
      });
      return;
    }
    if (msg.type === 'readingerror') {
      activeReaders.forEach(function(reader) {
        reader.dispatchEvent(new Event('readingerror'));
      });
      return;
    }
    var entry = pending.get(msg.id);
    if (!entry) return;
    pending.delete(msg.id);
    if (msg.error) entry.reject(makeError(msg.error));
    else entry.resolve(msg.result || {});
  };

  window.NDEFReader = NDEFReader;
  window.NDEFMessage = NDEFMessage;
  window.NDEFRecord = NDEFRecord;
  window.NDEFReadingEvent = NDEFReadingEvent;

  try { ch.postMessage(JSON.stringify({ id: 0, op: 'init' })); } catch (_) {}
})();
""".trimIndent()
}
