// ╔══════════════════════════════════════════════════════════════════╗
// ║  KaaHennaa Cloud Bridge — GAS v4 (Aman)                          ║
// ║  - Token rahasia (SHARED_SECRET) diverifikasi di setiap request  ║
// ║  - FOLDER_ID & SHARED_SECRET disimpan di Script Properties       ║
// ║  - LockService mencegah data hilang saat 2+ HP push bersamaan    ║
// ║  - Tombstone (_deleted) + LWW (updatedAt) tetap dipertahankan    ║
// ╚══════════════════════════════════════════════════════════════════╝
//
// CARA SETUP:
// 1. Buat folder di Google Drive, salin ID folder dari URL.
// 2. Buka Apps Script → Project Settings (ikon gerigi) → Script Properties.
//    Tambahkan dua properti:
//      FOLDER_ID     = <ID folder Google Drive>
//      SHARED_SECRET = <token acak panjang, min. 24 karakter>
// 3. Deploy → New deployment → Web app
//      Execute as     : Me
//      Who has access : Anyone
// 4. Salin URL /exec dan SHARED_SECRET ke menu Cloud Storage di aplikasi.
//
// JANGAN menulis FOLDER_ID atau SHARED_SECRET langsung di kode ini.

var PROPS = PropertiesService.getScriptProperties();

function getFolder() {
  var id = PROPS.getProperty('FOLDER_ID');
  if (!id) throw new Error('FOLDER_ID belum diisi di Script Properties');
  return DriveApp.getFolderById(id);
}

function getSecret() {
  var s = PROPS.getProperty('SHARED_SECRET');
  if (!s) throw new Error('SHARED_SECRET belum diisi di Script Properties');
  return s;
}

// Perbandingan string yang tidak membocorkan token lewat timing
function safeEquals(a, b) {
  a = String(a || '');
  b = String(b || '');
  if (a.length !== b.length) return false;
  var diff = 0;
  for (var i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

function _noKeyId(item) {
  var s = JSON.stringify(item);
  var h = 5381;
  for (var i = 0; i < s.length; i++) h = ((h * 33) ^ s.charCodeAt(i)) >>> 0;
  return '__nokey_' + h.toString(36);
}

// ── Merge dua array dengan tombstone + LWW (Last Write Wins) ────────
function mergeArray(oldArr, newArr, idField) {
  oldArr = oldArr || [];
  newArr = newArr || [];
  var map = {};

  oldArr.forEach(function(item) {
    if (!item) return;
    var key = item[idField];
    if (key === undefined || key === null || key === '') key = _noKeyId(item);
    map[String(key)] = item;
  });

  newArr.forEach(function(item) {
    if (!item) return;
    var key = item[idField];
    if (key === undefined || key === null || key === '') key = _noKeyId(item);
    var keyStr = String(key);
    var existing = map[keyStr];
    if (!existing) {
      map[keyStr] = item;
    } else {
      var oldTs = existing.updatedAt ? new Date(existing.updatedAt).getTime() : 0;
      var newTs = item.updatedAt ? new Date(item.updatedAt).getTime() : 0;
      if (newTs >= oldTs) map[keyStr] = item;
    }
  });

  return Object.values(map);
}

// ── Merge dua payload all.json ─────────────────────────────────────
function mergePayload(oldData, newData) {
  oldData = oldData || {};
  newData = newData || {};
  var result = JSON.parse(JSON.stringify(newData));

  var idFields = {
    bookings:                  'id',
    masterHenna:               'id',
    masterVendor:              'id',
    masterKuku:                'id',
    stokData:                  'id',
    pengeluaran:               'id',
    masterKategoriPengeluaran: 'id',
    riwayatPembayaran:         'id'
  };

  Object.keys(idFields).forEach(function(key) {
    result[key] = mergeArray(oldData[key] || [], newData[key] || [], idFields[key]);
  });

  // Merge tombstones: gabungkan daftar ID yang dihapus dari kedua sisi
  var oldTombs = oldData._tombstones || [];
  var newTombs = newData._tombstones || [];
  var tombSet = {};
  oldTombs.concat(newTombs).forEach(function(t) {
    if (t && t.id != null) tombSet[t.id + '|' + t.collection] = t;
  });
  result._tombstones = Object.values(tombSet);

  var now = new Date().toISOString();
  result._meta = {
    exportedAt: now,
    source:     'kaahennaa-merged',
    mergedAt:   now,
    summary: {
      jenisHenna:          (result.masterHenna               || []).filter(function(x){return !x._deleted;}).length,
      vendor:              (result.masterVendor              || []).filter(function(x){return !x._deleted;}).length,
      booking:             (result.bookings                  || []).filter(function(x){return !x._deleted;}).length,
      kuku:                (result.masterKuku                || []).filter(function(x){return !x._deleted;}).length,
      stok:                (result.stokData                  || []).filter(function(x){return !x._deleted;}).length,
      pengeluaran:         (result.pengeluaran               || []).filter(function(x){return !x._deleted;}).length,
      kategoriPengeluaran: (result.masterKategoriPengeluaran || []).filter(function(x){return !x._deleted;}).length
    }
  };

  return result;
}

function withLock(fn) {
  var lock = LockService.getScriptLock();
  if (!lock.tryLock(30000)) throw new Error('Server sedang sibuk, coba lagi sebentar');
  try {
    return fn();
  } finally {
    lock.releaseLock();
  }
}

function safeFilename(key) {
  return String(key || 'all').replace(/[^a-zA-Z0-9_-]/g, '') + '.json';
}

// ────────────────────────────────────────────────────────────────────
function doPost(e) {
  try {
    var data = JSON.parse((e && e.postData && e.postData.contents) || '{}');

    // Wajib token yang sama dengan SHARED_SECRET di Script Properties
    if (!safeEquals(data.token, getSecret())) {
      Utilities.sleep(500); // perlambat percobaan brute-force
      return json({ success: false, error: 'Token tidak valid. Periksa SHARED_SECRET di menu Cloud Storage.' });
    }

    var action = data.action;

    // ── TEST ────────────────────────────────────────────────────────
    if (action === 'test') {
      var folder = getFolder();
      return json({
        success: true,
        message: 'Koneksi OK! Folder: ' + folder.getName(),
        version: 'v4'
      });
    }

    // ── PUSH ────────────────────────────────────────────────────────
    if (action === 'push') {
      return withLock(function() {
        var folder = getFolder();
        var filename = safeFilename(data.key);
        var newPayload = data.payload || {};

        var existingIter = folder.getFilesByName(filename);
        var oldFile = existingIter.hasNext() ? existingIter.next() : null;

        if (oldFile) {
          try {
            var oldPayload = JSON.parse(oldFile.getBlob().getDataAsString());
            newPayload = mergePayload(oldPayload, newPayload);
          } catch (mergeErr) {
            Logger.log('mergePayload error: ' + mergeErr.toString());
          }
          oldFile.setContent(JSON.stringify(newPayload, null, 2));
          return json({
            success:  true,
            fileId:   oldFile.getId(),
            filename: filename,
            size:     JSON.stringify(newPayload).length,
            merged:   true
          });
        } else {
          var newFile = folder.createFile(
            filename,
            JSON.stringify(newPayload, null, 2),
            MimeType.PLAIN_TEXT
          );
          return json({
            success:  true,
            fileId:   newFile.getId(),
            filename: filename,
            size:     JSON.stringify(newPayload).length,
            merged:   false
          });
        }
      });
    }

    // ── PULL ────────────────────────────────────────────────────────
    if (action === 'pull') {
      var folder = getFolder();
      var filename = safeFilename(data.key);
      var files = folder.getFilesByName(filename);
      if (!files.hasNext()) {
        return json({ success: false, error: 'File ' + filename + ' belum ada di Drive' });
      }
      var file = files.next();
      var parsed = JSON.parse(file.getBlob().getDataAsString());
      return json({
        success:      true,
        payload:      parsed,
        lastModified: file.getLastUpdated().toISOString(),
        fileId:       file.getId()
      });
    }

    // ── DELETE TOMBSTONE (opsional) ─────────────────────────────────
    if (action === 'delete') {
      return withLock(function() {
        var folder = getFolder();
        var filename = 'all.json';
        var files = folder.getFilesByName(filename);
        if (!files.hasNext()) return json({ success: false, error: 'File belum ada' });
        var file = files.next();
        var payload = JSON.parse(file.getBlob().getDataAsString());

        var collection = String(data.collection || '');
        var itemId = String(data.id || '');
        var now = new Date().toISOString();

        if (payload[collection]) {
          payload[collection] = payload[collection].map(function(item) {
            if (String(item.id) === itemId) {
              return Object.assign({}, item, {
                _deleted:  true,
                deletedAt: now,
                updatedAt: now
              });
            }
            return item;
          });
        }

        payload._tombstones = payload._tombstones || [];
        payload._tombstones.push({
          id:         itemId,
          collection: collection,
          deletedAt:  now
        });

        file.setContent(JSON.stringify(payload, null, 2));
        return json({ success: true, deleted: itemId, collection: collection });
      });
    }

    return json({ success: false, error: 'Action tidak dikenal: ' + action });

  } catch (err) {
    return json({ success: false, error: err.toString() });
  }
}

function doGet(e) {
  return json({ status: 'KaaHennaa Cloud Bridge v4 OK' });
}

function json(obj) {
  return ContentService
    .createTextOutput(JSON.stringify(obj))
    .setMimeType(ContentService.MimeType.JSON);
}
