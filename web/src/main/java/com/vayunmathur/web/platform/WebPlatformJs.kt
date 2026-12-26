package com.vayunmathur.web.platform

/**
 * Document-start JavaScript polyfill implementing missing W3C Platform Capability Web APIs
 * over the browser-verified `WebMessageListener` bridge (`window.__maWebPlatform`):
 * - Web Share (`navigator.share`, `navigator.canShare`)
 * - Screen Wake Lock (`navigator.wakeLock`)
 * - File System Access (`showOpenFilePicker`, `showSaveFilePicker`, `showDirectoryPicker`)
 * - Contact Picker (`navigator.contacts`)
 * - Web Notifications (`window.Notification`)
 * - App Badging (`navigator.setAppBadge`, `navigator.clearAppBadge`)
 * - Shape Detection (`window.BarcodeDetector`)
 * - Async Clipboard fallback (`navigator.clipboard` with user consent on read)
 */
internal object WebPlatformJs {

    const val CHANNEL_NAME = "__maWebPlatform"

    val SCRIPT: String = """
(function() {
  if (window !== window.top) return;
  if (window.__maWebPlatformInstalled) return;
  var ch = window.$CHANNEL_NAME;
  if (!ch || typeof ch.postMessage !== 'function') return;

  var proto = (location.protocol || '').toLowerCase();
  var host = (location.hostname || '').toLowerCase();
  var isLoopback = host === 'localhost' || host === '127.0.0.1' || host === '[::1]' || host === '::1' || host.endsWith('.localhost');
  var secure = window.isSecureContext === true || proto === 'https:' || (proto === 'http:' && isLoopback);
  if (!secure) return;
  window.__maWebPlatformInstalled = true;

  var nextId = 1;
  var pending = new Map();
  var wakeLocks = new Map();
  var notifications = new Map();
  var notifPermission = 'default';
  var supportedBarcodes = ['aztec','codabar','code_39','code_93','code_128','data_matrix','ean_8','ean_13','itf','pdf417','qr_code','upc_a','upc_e'];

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

  function bytesToBase64(bytes) {
    var len = bytes.length;
    if (len === 0) return '';
    var CHUNK = 0x8000;
    var parts = [];
    for (var i = 0; i < len; i += CHUNK) {
      parts.push(String.fromCharCode.apply(null, bytes.subarray(i, Math.min(i + CHUNK, len))));
    }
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

  function blobToBase64(blob) {
    return new Promise(function(resolve, reject) {
      if (typeof blob.arrayBuffer === 'function') {
        blob.arrayBuffer().then(function(ab) { resolve(bytesToBase64(new Uint8Array(ab))); }, reject);
        return;
      }
      var r = new FileReader();
      r.onload = function() { resolve(bytesToBase64(new Uint8Array(r.result))); };
      r.onerror = function() { reject(new DOMException('Failed to read blob', 'NotReadableError')); };
      r.readAsArrayBuffer(blob);
    });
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

  // ---- 1. Web Share API ----
  if (typeof navigator.share !== 'function') {
    var canShareFn = function(data) {
      if (!data || typeof data !== 'object') return false;
      var hasText = Boolean(data.title || data.text || data.url);
      var hasFiles = Array.isArray(data.files) && data.files.length > 0;
      if (!hasText && !hasFiles) return false;
      if (data.url !== undefined && data.url !== '') {
        try {
          var u = new URL(String(data.url), location.href);
          if (u.protocol !== 'https:' && u.protocol !== 'http:' && u.protocol !== 'mailto:') return false;
        } catch (_) { return false; }
      }
      if (hasFiles) {
        for (var i = 0; i < data.files.length; i++) {
          if (!(data.files[i] instanceof Blob)) return false;
        }
      }
      return true;
    };
    var shareFn = function(data) {
      if (!canShareFn(data)) return Promise.reject(new TypeError('Invalid share data'));
      var resolvedUrl = data.url ? new URL(String(data.url), location.href).href : null;
      var fileList = Array.isArray(data.files) ? data.files : [];
      return Promise.all(fileList.map(function(f) {
        return blobToBase64(f).then(function(b64) {
          return { name: String(f.name || 'file'), type: String(f.type || 'application/octet-stream'), dataBase64: b64 };
        });
      })).then(function(encodedFiles) {
        return rpc('share', {
          share: {
            title: data.title != null ? String(data.title) : null,
            text: data.text != null ? String(data.text) : null,
            url: resolvedUrl,
            files: encodedFiles
          }
        }).then(function() {});
      });
    };
    try { Object.defineProperty(navigator, 'canShare', { value: canShareFn, configurable: true, enumerable: true }); } catch (_) {}
    try { Object.defineProperty(navigator, 'share', { value: shareFn, configurable: true, enumerable: true }); } catch (_) {}
  }

  // ---- 2. Screen Wake Lock API ----
  function WakeLockSentinel(lockId) {
    var target = new EventTarget();
    Object.setPrototypeOf(target, WakeLockSentinel.prototype);
    target._lockId = lockId;
    target.type = 'screen';
    target.released = false;
    target._onrelease = null;
    return target;
  }
  WakeLockSentinel.prototype = Object.create(EventTarget.prototype);
  WakeLockSentinel.prototype.constructor = WakeLockSentinel;
  Object.defineProperty(WakeLockSentinel.prototype, 'onrelease', {
    get: function() { return this._onrelease; },
    set: function(fn) {
      if (this._onrelease) this.removeEventListener('release', this._onrelease);
      this._onrelease = typeof fn === 'function' ? fn : null;
      if (this._onrelease) this.addEventListener('release', this._onrelease);
    },
    configurable: true,
    enumerable: true
  });
  WakeLockSentinel.prototype.release = function() {
    var self = this;
    if (self.released) return Promise.resolve();
    self.released = true;
    wakeLocks.delete(self._lockId);
    return rpc('wakeLockRelease', { lockId: self._lockId }).then(function() {
      self.dispatchEvent(new Event('release'));
    });
  };
  var wakeLockApi = {
    request: function(type) {
      if (type !== undefined && type !== 'screen') {
        return Promise.reject(new TypeError("WakeLockType must be 'screen'"));
      }
      if (document.visibilityState === 'hidden') {
        return Promise.reject(new DOMException('The requesting page is not visible', 'NotAllowedError'));
      }
      return rpc('wakeLockRequest', {}).then(function(res) {
        var s = new WakeLockSentinel(res.lockId | 0);
        wakeLocks.set(s._lockId, s);
        return s;
      });
    }
  };
  try { Object.defineProperty(navigator, 'wakeLock', { value: wakeLockApi, configurable: true, enumerable: true }); } catch (_) {}
  if (typeof window.WakeLockSentinel !== 'function') window.WakeLockSentinel = WakeLockSentinel;

  // ---- 3. File System Access API ----
  if (typeof window.showOpenFilePicker !== 'function') {
    function collectAcceptTypes(options) {
      var out = [];
      if (!options || !Array.isArray(options.types)) return out;
      options.types.forEach(function(t) {
        if (!t || !t.accept || typeof t.accept !== 'object') return;
        Object.keys(t.accept).forEach(function(mime) {
          out.push(String(mime));
          var exts = t.accept[mime];
          if (Array.isArray(exts)) exts.forEach(function(ext) { out.push(String(ext)); });
          else if (typeof exts === 'string') out.push(exts);
        });
      });
      return out;
    }

    function encodeWritableData(data) {
      if (typeof data === 'string') return Promise.resolve(bytesToBase64(new TextEncoder().encode(data)));
      if (data instanceof Blob) return blobToBase64(data);
      if (data instanceof ArrayBuffer) return Promise.resolve(bytesToBase64(new Uint8Array(data)));
      if (ArrayBuffer.isView(data)) {
        return Promise.resolve(bytesToBase64(new Uint8Array(data.buffer, data.byteOffset, data.byteLength)));
      }
      return Promise.reject(new TypeError('Unsupported write data'));
    }

    function FileSystemWritableFileStream(streamId) {
      this._streamId = streamId;
      this._closed = false;
    }
    FileSystemWritableFileStream.prototype.write = function(data) {
      var self = this;
      if (self._closed) return Promise.reject(new TypeError('Stream is closed'));
      if (data && typeof data === 'object' && !(data instanceof Blob) && !(data instanceof ArrayBuffer) && !ArrayBuffer.isView(data) && typeof data.type === 'string') {
        if (data.type === 'seek') return self.seek(data.position | 0);
        if (data.type === 'truncate') return self.truncate(data.size | 0);
        if (data.type === 'write') {
          return encodeWritableData(data.data).then(function(b64) {
            var p = { streamId: self._streamId, data: b64 };
            if (typeof data.position === 'number') p.position = data.position | 0;
            return rpc('fsWrite', p).then(function() {});
          });
        }
        return Promise.reject(new TypeError('Unknown write command type: ' + data.type));
      }
      return encodeWritableData(data).then(function(b64) {
        return rpc('fsWrite', { streamId: self._streamId, data: b64 }).then(function() {});
      });
    };
    FileSystemWritableFileStream.prototype.seek = function(position) {
      return rpc('fsSeek', { streamId: this._streamId, position: position | 0 }).then(function() {});
    };
    FileSystemWritableFileStream.prototype.truncate = function(size) {
      return rpc('fsTruncate', { streamId: this._streamId, size: size | 0 }).then(function() {});
    };
    FileSystemWritableFileStream.prototype.close = function() {
      this._closed = true;
      return rpc('fsCloseWritable', { streamId: this._streamId }).then(function() {});
    };
    FileSystemWritableFileStream.prototype.abort = function() {
      this._closed = true;
      return rpc('fsAbortWritable', { streamId: this._streamId }).then(function() {});
    };

    function FileSystemHandle(desc) {
      this._handleId = String(desc.handleId);
      this.kind = String(desc.kind);
      this.name = String(desc.name || '');
    }
    FileSystemHandle.prototype.queryPermission = function() { return Promise.resolve('granted'); };
    FileSystemHandle.prototype.requestPermission = function() { return Promise.resolve('granted'); };
    FileSystemHandle.prototype.isSameEntry = function(other) {
      if (!(other instanceof FileSystemHandle)) return Promise.resolve(false);
      return rpc('fsIsSameEntry', { handleId: this._handleId, otherHandleId: other._handleId }).then(function(res) {
        return Boolean(res && res.same);
      });
    };

    function FileSystemFileHandle(desc) {
      FileSystemHandle.call(this, desc);
    }
    FileSystemFileHandle.prototype = Object.create(FileSystemHandle.prototype);
    FileSystemFileHandle.prototype.constructor = FileSystemFileHandle;
    FileSystemFileHandle.prototype.getFile = function() {
      return rpc('fsGetFile', { handleId: this._handleId }).then(function(res) {
        var f = res.file || {};
        var bytes = fromBase64Bytes(f.dataBase64 || '');
        return new File([bytes], f.name || 'file', { type: f.type || '', lastModified: f.lastModified || Date.now() });
      });
    };
    FileSystemFileHandle.prototype.createWritable = function(options) {
      var keep = Boolean(options && options.keepExistingData);
      return rpc('fsCreateWritable', { handleId: this._handleId, keepExistingData: keep }).then(function(res) {
        return new FileSystemWritableFileStream(res.streamId);
      });
    };

    function wrapHandle(desc) {
      return desc.kind === 'directory' ? new FileSystemDirectoryHandle(desc) : new FileSystemFileHandle(desc);
    }

    function makeAsyncIter(listPromise, mapper) {
      var idx = 0;
      var items = null;
      var iter = {
        next: function() {
          var p = items ? Promise.resolve(items) : listPromise.then(function(arr) { items = arr; return arr; });
          return p.then(function(arr) {
            if (idx >= arr.length) return { value: undefined, done: true };
            return { value: mapper(arr[idx++]), done: false };
          });
        }
      };
      if (typeof Symbol !== 'undefined' && Symbol.asyncIterator) {
        iter[Symbol.asyncIterator] = function() { return iter; };
      }
      return iter;
    }

    function FileSystemDirectoryHandle(desc) {
      FileSystemHandle.call(this, desc);
    }
    FileSystemDirectoryHandle.prototype = Object.create(FileSystemHandle.prototype);
    FileSystemDirectoryHandle.prototype.constructor = FileSystemDirectoryHandle;
    FileSystemDirectoryHandle.prototype._list = function() {
      return rpc('fsListDir', { handleId: this._handleId }).then(function(res) {
        return (res.handles || []).map(wrapHandle);
      });
    };
    FileSystemDirectoryHandle.prototype.entries = function() {
      return makeAsyncIter(this._list(), function(h) { return [h.name, h]; });
    };
    FileSystemDirectoryHandle.prototype.keys = function() {
      return makeAsyncIter(this._list(), function(h) { return h.name; });
    };
    FileSystemDirectoryHandle.prototype.values = function() {
      return makeAsyncIter(this._list(), function(h) { return h; });
    };
    if (typeof Symbol !== 'undefined' && Symbol.asyncIterator) {
      FileSystemDirectoryHandle.prototype[Symbol.asyncIterator] = FileSystemDirectoryHandle.prototype.entries;
    }
    FileSystemDirectoryHandle.prototype.getFileHandle = function(name, options) {
      return rpc('fsGetChild', {
        handleId: this._handleId,
        name: String(name),
        kind: 'file',
        create: Boolean(options && options.create)
      }).then(function(res) { return new FileSystemFileHandle(res.handle); });
    };
    FileSystemDirectoryHandle.prototype.getDirectoryHandle = function(name, options) {
      return rpc('fsGetChild', {
        handleId: this._handleId,
        name: String(name),
        kind: 'directory',
        create: Boolean(options && options.create)
      }).then(function(res) { return new FileSystemDirectoryHandle(res.handle); });
    };
    FileSystemDirectoryHandle.prototype.removeEntry = function(name, options) {
      return rpc('fsRemoveEntry', {
        handleId: this._handleId,
        name: String(name),
        recursive: Boolean(options && options.recursive)
      }).then(function() {});
    };
    FileSystemDirectoryHandle.prototype.resolve = function(possibleDescendant) {
      if (!(possibleDescendant instanceof FileSystemHandle)) return Promise.resolve(null);
      return this.isSameEntry(possibleDescendant).then(function(same) {
        return same ? [] : [possibleDescendant.name];
      });
    };

    window.FileSystemHandle = FileSystemHandle;
    window.FileSystemFileHandle = FileSystemFileHandle;
    window.FileSystemDirectoryHandle = FileSystemDirectoryHandle;
    window.FileSystemWritableFileStream = FileSystemWritableFileStream;
    window.showOpenFilePicker = function(options) {
      return rpc('fsShowOpen', {
        fsOpen: { multiple: Boolean(options && options.multiple), acceptTypes: collectAcceptTypes(options) }
      }).then(function(res) { return (res.handles || []).map(function(h) { return new FileSystemFileHandle(h); }); });
    };
    window.showSaveFilePicker = function(options) {
      return rpc('fsShowSave', {
        fsSave: {
          suggestedName: (options && options.suggestedName) ? String(options.suggestedName) : 'untitled',
          acceptTypes: collectAcceptTypes(options)
        }
      }).then(function(res) { return new FileSystemFileHandle(res.handle); });
    };
    window.showDirectoryPicker = function() {
      return rpc('fsShowDir', {}).then(function(res) { return new FileSystemDirectoryHandle(res.handle); });
    };
  }

  // ---- 4. Contact Picker API ----
  if (!navigator.contacts || typeof navigator.contacts.select !== 'function') {
    var contactsApi = {
      getProperties: function() {
        return rpc('contactsProperties', {}).then(function(res) { return res.properties || ['name', 'email', 'tel']; });
      },
      select: function(properties, options) {
        if (!Array.isArray(properties) || properties.length === 0) {
          return Promise.reject(new TypeError('properties must be a non-empty array'));
        }
        return rpc('contactsSelect', {
          properties: properties.map(String),
          multiple: Boolean(options && options.multiple)
        }).then(function(res) { return res.contacts || []; });
      }
    };
    try { Object.defineProperty(navigator, 'contacts', { value: contactsApi, configurable: true, enumerable: true }); } catch (_) {}
  }

  // ---- 5. Web Notifications API ----
  if (typeof window.Notification !== 'function') {
    var notifCounter = 1;
    function Notification(title, options) {
      var opts = options || {};
      var target = new EventTarget();
      Object.setPrototypeOf(target, Notification.prototype);
      target._id = 'n-' + (notifCounter++);
      target.title = String(title);
      target.body = opts.body != null ? String(opts.body) : '';
      target.tag = opts.tag != null ? String(opts.tag) : '';
      target.silent = Boolean(opts.silent);
      target.icon = opts.icon != null ? String(opts.icon) : '';
      target.data = opts.data !== undefined ? opts.data : null;
      target._onclick = null;
      target._onclose = null;
      target._onerror = null;
      target._onshow = null;
      notifications.set(target._id, target);
      rpc('notifShow', {
        clientId: target._id,
        title: target.title,
        body: target.body,
        tag: target.tag,
        silent: target.silent
      }).then(function() {
        target.dispatchEvent(new Event('show'));
      }, function() {
        notifications.delete(target._id);
        target.dispatchEvent(new Event('error'));
      });
      return target;
    }
    Notification.prototype = Object.create(EventTarget.prototype);
    Notification.prototype.constructor = Notification;
    ['click', 'close', 'error', 'show'].forEach(function(evName) {
      Object.defineProperty(Notification.prototype, 'on' + evName, {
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
    Notification.prototype.close = function() {
      notifications.delete(this._id);
      rpc('notifClose', { clientId: this._id }).catch(function() {});
    };
    Object.defineProperty(Notification, 'permission', {
      get: function() {
        scheduleInit();
        return notifPermission;
      },
      configurable: true,
      enumerable: true
    });
    Notification.requestPermission = function(callback) {
      return rpc('notifRequestPermission', {}).then(function(res) {
        initSent = true;
        notifPermission = (res && res.permission) || 'denied';
        if (typeof callback === 'function') {
          try { callback(notifPermission); } catch (_) {}
        }
        return notifPermission;
      });
    };
    window.Notification = Notification;
  }

  // ---- 6. App Badging API ----
  if (typeof navigator.setAppBadge !== 'function') {
    var setAppBadge = function(contents) {
      if (contents !== undefined) {
        var n = Number(contents);
        if (!isFinite(n) || n < 0 || Math.floor(n) !== n) {
          return Promise.reject(new TypeError('Badge count must be a non-negative integer'));
        }
        return rpc('badgeSet', { count: n }).then(function() {});
      }
      return rpc('badgeSet', {}).then(function() {});
    };
    var clearAppBadge = function() {
      return rpc('badgeClear', {}).then(function() {});
    };
    try { Object.defineProperty(navigator, 'setAppBadge', { value: setAppBadge, configurable: true, enumerable: true }); } catch (_) {}
    try { Object.defineProperty(navigator, 'clearAppBadge', { value: clearAppBadge, configurable: true, enumerable: true }); } catch (_) {}
  }

  // ---- 7. Shape Detection — BarcodeDetector API ----
  if (typeof window.BarcodeDetector !== 'function') {
    function BarcodeDetector(options) {
      var fmts = [];
      if (options && options.formats !== undefined) {
        if (!Array.isArray(options.formats) || options.formats.length === 0) {
          throw new TypeError('formats must be a non-empty array');
        }
        for (var i = 0; i < options.formats.length; i++) {
          var f = String(options.formats[i]);
          if (supportedBarcodes.indexOf(f) === -1) throw new TypeError('Unsupported barcode format: ' + f);
          fmts.push(f);
        }
      }
      this._formats = fmts;
    }
    BarcodeDetector.getSupportedFormats = function() {
      return Promise.resolve(supportedBarcodes.slice());
    };
    function sourceToPngBase64(src) {
      if (src instanceof Blob) return blobToBase64(src);
      var w = 0, h = 0;
      if (src instanceof ImageData) { w = src.width; h = src.height; }
      else if (src && typeof src.naturalWidth === 'number') { w = src.naturalWidth || src.width; h = src.naturalHeight || src.height; }
      else if (src && typeof src.videoWidth === 'number') { w = src.videoWidth || src.width; h = src.videoHeight || src.height; }
      else if (src && typeof src.width === 'number' && typeof src.height === 'number') { w = src.width; h = src.height; }
      if (w <= 0 || h <= 0) return Promise.reject(new DOMException('Invalid image source', 'InvalidStateError'));
      var scale = Math.min(1, 1024 / Math.max(w, h));
      var cw = Math.max(1, Math.round(w * scale));
      var chh = Math.max(1, Math.round(h * scale));
      var canvas = document.createElement('canvas');
      canvas.width = cw;
      canvas.height = chh;
      var ctx2d = canvas.getContext('2d');
      if (src instanceof ImageData) {
        var tmp = document.createElement('canvas');
        tmp.width = w;
        tmp.height = h;
        tmp.getContext('2d').putImageData(src, 0, 0);
        ctx2d.drawImage(tmp, 0, 0, cw, chh);
      } else {
        ctx2d.drawImage(src, 0, 0, cw, chh);
      }
      var dataUrl = canvas.toDataURL('image/png');
      var comma = dataUrl.indexOf(',');
      return Promise.resolve({ b64: comma >= 0 ? dataUrl.slice(comma + 1) : '', invScale: 1 / scale });
    }
    BarcodeDetector.prototype.detect = function(image) {
      var self = this;
      return sourceToPngBase64(image).then(function(info) {
        var b64 = typeof info === 'string' ? info : info.b64;
        var inv = typeof info === 'string' ? 1 : info.invScale;
        return rpc('barcodeDetect', { data: b64, formats: self._formats }).then(function(res) {
          return (res.barcodes || []).map(function(b) {
            var box = b.boundingBox || { x: 0, y: 0, width: 0, height: 0 };
            var rect = typeof DOMRectReadOnly === 'function'
              ? new DOMRectReadOnly(box.x * inv, box.y * inv, box.width * inv, box.height * inv)
              : { x: box.x * inv, y: box.y * inv, width: box.width * inv, height: box.height * inv, top: box.y * inv, left: box.x * inv, right: (box.x + box.width) * inv, bottom: (box.y + box.height) * inv };
            return {
              rawValue: String(b.rawValue || ''),
              format: String(b.format || 'unknown'),
              boundingBox: rect,
              cornerPoints: (b.cornerPoints || []).map(function(pt) { return { x: pt.x * inv, y: pt.y * inv }; })
            };
          });
        });
      });
    };
    window.BarcodeDetector = BarcodeDetector;
  }

  // ---- 8. Async Clipboard fallback (user consent on read) ----
  (function installClipboard() {
    var nativeClip = navigator.clipboard;
    var writeText = function(text) {
      var str = String(text);
      if (nativeClip && typeof nativeClip.writeText === 'function') {
        return nativeClip.writeText(str).catch(function() {
          return rpc('clipboardWriteText', { text: str }).then(function() {});
        });
      }
      return rpc('clipboardWriteText', { text: str }).then(function() {});
    };
    var readText = function() {
      return rpc('clipboardReadText', {}).then(function(res) { return String((res && res.text) || ''); });
    };
    var read = function() {
      return readText().then(function(txt) {
        var blob = new Blob([txt], { type: 'text/plain' });
        if (typeof ClipboardItem === 'function') return [new ClipboardItem({ 'text/plain': blob })];
        return [{ types: ['text/plain'], getType: function() { return Promise.resolve(blob); } }];
      });
    };
    var write = function(items) {
      if (!Array.isArray(items) || items.length === 0) return Promise.resolve();
      var item = items[0];
      if (item && typeof item.getType === 'function' && item.types && item.types.indexOf('text/plain') !== -1) {
        return item.getType('text/plain').then(function(blob) { return blob.text(); }).then(writeText);
      }
      return Promise.reject(new DOMException('Only text/plain clipboard items are supported', 'NotAllowedError'));
    };
    var clipWrapper = {
      writeText: writeText,
      readText: readText,
      read: read,
      write: write
    };
    try { Object.defineProperty(navigator, 'clipboard', { value: clipWrapper, configurable: true, enumerable: true }); } catch (_) {}
  })();

  ch.onmessage = function(e) {
    var msg;
    try { msg = JSON.parse(e.data); } catch (_) { return; }
    if (!msg) return;
    if (msg.type === 'notifPermission') {
      notifPermission = String(msg.permission || 'default');
      return;
    }
    if (msg.type === 'wakeLockReleased') {
      var sentinel = wakeLocks.get(msg.lockId | 0);
      if (sentinel && !sentinel.released) {
        sentinel.released = true;
        wakeLocks.delete(sentinel._lockId);
        sentinel.dispatchEvent(new Event('release'));
      }
      return;
    }
    if (msg.type === 'notifEvent') {
      var n = notifications.get(String(msg.clientId || ''));
      if (n) {
        if (msg.event === 'close') notifications.delete(n._id);
        n.dispatchEvent(new Event(String(msg.event || 'click')));
      }
      return;
    }
    var entry = pending.get(msg.id);
    if (!entry) return;
    pending.delete(msg.id);
    if (msg.error) entry.reject(makeError(msg.error));
    else entry.resolve(msg.result || {});
  };
})();
""".trimIndent()
}
