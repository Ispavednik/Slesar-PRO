const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');

function createMockIndexedDb() {
  const dbs = new Map();
  let nextId = 1;
  return {
    _dbs: dbs,
    open(name) {
      const req = {
        result: null,
        error: null,
        onupgradeneeded: null,
        onsuccess: null,
        onerror: null,
      };
      if (!dbs.has(name)) {
        dbs.set(name, new Map());
      }
      const stores = dbs.get(name);
      const dbObj = {
        objectStoreNames: {
          contains: (storeName) => stores.has(storeName),
        },
        createObjectStore: (storeName) => {
          if (!stores.has(storeName)) stores.set(storeName, new Map());
        },
        transaction: (storeName, mode) => {
          if (!stores.has(storeName)) stores.set(storeName, new Map());
          const store = stores.get(storeName);
          const tx = { oncomplete: null, onabort: null, onerror: null, error: null };
          const objStore = {
            get(key) {
              const r = { result: store.has(key) ? store.get(key) : undefined };
              queueMicrotask(() => { if (tx.oncomplete) tx.oncomplete(); });
              return r;
            },
            put(val, key) {
              store.set(key, val);
              const r = { result: key };
              queueMicrotask(() => { if (tx.oncomplete) tx.oncomplete(); });
              return r;
            },
            add(val) {
              const id = nextId++;
              store.set(id, val);
              const r = { result: id };
              queueMicrotask(() => { if (tx.oncomplete) tx.oncomplete(); });
              return r;
            },
            delete(key) {
              store.delete(key);
              const r = { result: undefined };
              queueMicrotask(() => { if (tx.oncomplete) tx.oncomplete(); });
              return r;
            },
          };
          return objStoreProxy(tx, objStore);
        },
        close() {},
      };
      queueMicrotask(() => {
        req.result = dbObj;
        if (req.onupgradeneeded) req.onupgradeneeded();
        if (req.onsuccess) req.onsuccess();
      });
      return req;
    },
  };
}

function objStoreProxy(tx, objStore) {
  return {
    get oncomplete() { return tx.oncomplete; },
    set oncomplete(fn) { tx.oncomplete = fn; },
    get onabort() { return tx.onabort; },
    set onabort(fn) { tx.onabort = fn; },
    get onerror() { return tx.onerror; },
    set onerror(fn) { tx.onerror = fn; },
    objectStore: () => objStore,
  };
}

(async () => {
  const D = require('../www/project-drawing.js');
  const mockDb = createMockIndexedDb();
  const sampleData = 'data:image/png;base64,AAAA';
  const ref = await D.storeOriginal(mockDb, sampleData);
  assert.equal(ref.id, 1);
  assert.equal(mockDb._dbs.get('technolog-original-drawings').get('photos').size, 1);
  assert.equal(await D.deleteOriginal(mockDb, ref.id), true);
  assert.equal(mockDb._dbs.get('technolog-original-drawings').get('photos').size, 0);
  assert.equal(await D.deleteOriginal(null, 1), false);
  assert.equal(await D.deleteOriginal(mockDb, 0), false);

  const html = fs.readFileSync(path.join(__dirname, '../www/index.html'), 'utf8');
  let script = html.match(/<script>([\s\S]*?)<\/script>/)[1];
  const pos = script.lastIndexOf('})();');
  script =
    script.slice(0, pos) +
    `globalThis.test={get state(){return state},set state(v){state=v},createDefaultState,initProjectStore,restoreWorkspace,persistWorkspace,loadProjects,saveProjects,saveCurrentProject,cleanupOrphanedPhotos,PROJ_KEY,WORKSPACE_KEY};` +
    script.slice(pos);

  const lsMap = new Map();
  const ctx = {
    URL,
    console,
    setTimeout,
    clearTimeout,
    document: {
      readyState: 'loading',
      addEventListener() {},
      getElementById() { return { textContent: '' }; },
    },
    window: {
      addEventListener() {},
      indexedDB: mockDb,
      localStorage: {
        getItem: (k) => (lsMap.has(k) ? lsMap.get(k) : null),
        setItem: (k, v) => lsMap.set(k, v),
        removeItem: (k) => lsMap.delete(k),
      },
      TechnoDrawing: D,
    },
  };
  vm.createContext(ctx);
  vm.runInContext(script, ctx);

  const a = ctx.test;
  const legacyState = JSON.parse(JSON.stringify(a.createDefaultState()));
  legacyState.photoDataUrl = 'data:image/jpeg;base64,BBBB';
  lsMap.set(a.PROJ_KEY, JSON.stringify([{ id: 'p_legacy', name: 'Legacy', date: '30.12.2026', state: legacyState }]));
  lsMap.set(a.WORKSPACE_KEY, JSON.stringify({ schema: 1, state: legacyState }));

  await a.initProjectStore();
  assert.equal(lsMap.has(a.PROJ_KEY), false, 'PROJ_KEY should be migrated out of localStorage');
  assert.equal(lsMap.has(a.WORKSPACE_KEY), false, 'WORKSPACE_KEY should be migrated out of localStorage');

  const migrated = a.loadProjects();
  assert.equal(migrated.length, 1);
  assert.equal(migrated[0].state.photoDataUrl, '');
  assert.ok(migrated[0].state.photoRef && Number.isInteger(migrated[0].state.photoRef.id));
  const refId = migrated[0].state.photoRef.id;
  assert.equal(mockDb._dbs.get('technolog-original-drawings').get('photos').has(refId), true);

  // Saving works even when localStorage throws quota error
  ctx.window.localStorage.setItem = () => { throw Error('quota'); };
  assert.equal(a.saveCurrentProject('Кожух1'), true);
  assert.equal(a.loadProjects().length, 2);

  // Deleting a project cleans up orphaned original photo from IndexedDB
  const refToDelete = { id: 999, key: D.key(sampleData) };
  mockDb._dbs.get('technolog-original-drawings').get('photos').set(999, sampleData);
  a.cleanupOrphanedPhotos([{ id: 'p_del', state: { photoRef: refToDelete } }], a.loadProjects(), a.state);
  await new Promise((r) => setTimeout(r, 20));
  assert.equal(mockDb._dbs.get('technolog-original-drawings').get('photos').has(999), false);

  console.log('PASS: IndexedDB project storage, localStorage migration, quota bypass, and orphaned photo cleanup');
})().catch((err) => {
  console.error(err);
  process.exitCode = 1;
});
