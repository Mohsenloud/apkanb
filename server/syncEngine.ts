export type SyncDirection = 'smart_merge' | 'pull_from_peer' | 'push_to_peer';
export type ConflictResolutionStrategy = 'newer_wins' | 'local_wins' | 'remote_wins';
export type TombstonePolicy = 'keep_existing' | 'respect_deletions';

export type SyncEntityKey =
  | 'products'
  | 'invoices'
  | 'purchaseInvoices'
  | 'inboundReceipts'
  | 'customers'
  | 'customerTransactions'
  | 'movements'
  | 'directTransfers'
  | 'savedVehicles'
  | 'users';

export type SyncModuleGroupKey =
  | 'products'
  | 'invoices'
  | 'purchaseInvoices'
  | 'customers'
  | 'movements'
  | 'users'
  | 'settings';

export type DiffStatus =
  | 'only_local'
  | 'only_remote'
  | 'both_modified'
  | 'deleted_local'
  | 'deleted_remote';

export interface DiffItemPreview {
  id: string;
  entityKey: SyncEntityKey;
  moduleKey: SyncModuleGroupKey;
  status: DiffStatus;
  label: string;
  localSummary: string;
  remoteSummary: string;
  localUpdatedAt?: string;
  remoteUpdatedAt?: string;
  recommendedWinner?: 'local' | 'remote';
}

export interface ModuleDiffSummary {
  moduleKey: SyncModuleGroupKey;
  title: string;
  localCount: number;
  remoteCount: number;
  identicalCount: number;
  onlyLocalCount: number;
  onlyRemoteCount: number;
  bothModifiedCount: number;
  deletedLocalCount: number;
  deletedRemoteCount: number;
  settingsChanged?: boolean;
  categoriesOnlyLocal?: string[];
  categoriesOnlyRemote?: string[];
}

export interface ServerCompareSummary {
  localMeta: {
    storeName: string;
    serverRoleLabel: 'primary' | 'standby';
    revision: number;
    updatedAt: string;
    checksum: string;
  };
  remoteMeta: {
    storeName: string;
    serverRoleLabel: 'primary' | 'standby';
    revision: number;
    updatedAt: string;
    checksum: string;
    source: 'peer_server' | 'uploaded_file';
    peerName?: string;
    peerUrl?: string;
  };
  areIdentical: boolean;
  totals: {
    onlyLocal: number;
    onlyRemote: number;
    bothModified: number;
    deletedLocal: number;
    deletedRemote: number;
    identical: number;
  };
  modules: ModuleDiffSummary[];
  samples: DiffItemPreview[];
  truncatedSamplesCount: number;
}

const PEER_CONFIG_SETTING_KEYS = new Set<string>([
  'peerSyncEnabled',
  'serverRoleLabel',
  'peerServerName',
  'peerServerUrl',
  'peerSyncSecret',
  'peerSyncSecretConfigured',
  'peerAutoSyncEnabled',
  'peerAutoSyncIntervalMinutes',
  'peerAutoSyncDirection',
  'peerLastSyncAt',
  'peerLastSyncStatus',
  'peerLastSyncMessage',
]);

export function preserveLocalPeerSettings(targetSettings: any, localSettings: any): any {
  const merged = { ...(targetSettings && typeof targetSettings === 'object' ? targetSettings : {}) };
  if (localSettings && typeof localSettings === 'object') {
    for (const key of PEER_CONFIG_SETTING_KEYS) {
      if (Object.prototype.hasOwnProperty.call(localSettings, key)) {
        merged[key] = localSettings[key];
      }
    }
  }
  return merged;
}

export function stripPeerSecretsFromSettings(settings: any): any {
  if (!settings || typeof settings !== 'object') return settings;
  const copy = { ...settings };
  for (const key of PEER_CONFIG_SETTING_KEYS) {
    delete copy[key];
  }
  return copy;
}

function stableSortValue(value: any): any {
  if (Array.isArray(value)) {
    return value.map(stableSortValue);
  }
  if (value && typeof value === 'object') {
    const sorted: Record<string, any> = {};
    const keys = Object.keys(value).sort();
    for (const k of keys) {
      const v = value[k];
      if (v !== undefined) {
        sorted[k] = stableSortValue(v);
      }
    }
    return sorted;
  }
  return value;
}

export function canonicalJson(value: any): string {
  return JSON.stringify(stableSortValue(value));
}

function normalizeCategoryKey(val: any): string {
  return String(val || '')
    .replace(/[\u200B\uFEFF]/g, '')
    .replace(/[يیى]/g, 'ی')
    .replace(/[كک]/g, 'ک')
    .replace(/\s+/g, ' ')
    .trim()
    .toLowerCase();
}

export function getEntityTimestampMs(item: any): number {
  if (!item || typeof item !== 'object') return 0;
  const candidates = [
    item.updatedAt,
    item.convertedAt,
    item.paidDate,
    item.verifiedDate,
    item.dispatchedAt,
    item.createdAt,
  ];
  for (const c of candidates) {
    if (typeof c === 'number' && Number.isFinite(c) && c > 0) return c;
    if (typeof c === 'string' && c.trim()) {
      const parsed = Date.parse(c);
      if (!Number.isNaN(parsed) && parsed > 0) return parsed;
    }
  }
  return 0;
}

function formatMoneyShort(num: any): string {
  const n = Number(num);
  if (!Number.isFinite(n)) return '0';
  return n.toLocaleString('en-US');
}

function describeEntity(entityKey: SyncEntityKey, item: any): { label: string; summary: string } {
  if (!item || typeof item !== 'object') {
    return { label: 'رکورد نامشخص', summary: '' };
  }
  switch (entityKey) {
    case 'products':
      return {
        label: String(item.name || item.code || item.id),
        summary: `کد: ${item.code || '—'} · موجودی: ${Number(item.stock ?? 0)} ${item.unit || 'عدد'} · فروش: ${formatMoneyShort(item.sellPrice)}`,
      };
    case 'invoices':
      return {
        label: `${item.isProforma ? 'پیش‌فاکتور' : 'فاکتور'} ${item.invoiceNumber || item.id}`,
        summary: `${item.customerName || 'مشتری'} · تاریخ: ${item.date || '—'} · مبلغ: ${formatMoneyShort(item.finalTotal)}`,
      };
    case 'purchaseInvoices':
      return {
        label: `فاکتور خرید ${item.invoiceNumber || item.id}`,
        summary: `${item.supplierName || 'تامین‌کننده'} · تاریخ: ${item.date || '—'} · مبلغ: ${formatMoneyShort(item.finalTotal)}`,
      };
    case 'inboundReceipts':
      return {
        label: `رسید ورود ${item.receiptNumber || item.id}`,
        summary: `${item.supplierName || '—'} · تاریخ: ${item.date || '—'} · وضعیت: ${item.status || '—'}`,
      };
    case 'customers':
      return {
        label: String(item.name || item.id),
        summary: `تلفن: ${item.phone || '—'} · نوع: ${item.customerType === 'colleague' ? 'همکار' : 'عادی'}`,
      };
    case 'customerTransactions':
      return {
        label: `${item.type === 'deposit' ? 'واریزی' : 'بدهی'}: ${item.title || item.id}`,
        summary: `${item.customerName || 'مشتری'} · تاریخ: ${item.date || '—'} · مبلغ: ${formatMoneyShort(item.amount)}`,
      };
    case 'movements':
      return {
        label: String(item.productName || item.id),
        summary: `نوع: ${item.type || '—'} · تعداد: ${Number(item.quantity ?? 0)} · تاریخ: ${item.date || '—'}`,
      };
    case 'directTransfers':
      return {
        label: `حواله ${item.transferNumber || item.id}`,
        summary: `${item.title || item.receiverName || '—'} · تاریخ: ${item.dispatchedAt || '—'}`,
      };
    case 'savedVehicles':
      return {
        label: String(item.vehicleType || item.vehicleInfo || item.id),
        summary: `پلاک/مشخصات: ${item.plateNumber || item.vehicleInfo || '—'} · راننده: ${item.driverName || '—'}`,
      };
    case 'users':
      return {
        label: String(item.fullName || item.username || item.id),
        summary: `نام کاربری: ${item.username || '—'} · نقش: ${item.roleTitle || item.role || '—'}`,
      };
  }
}

function getComparableClone(entityKey: SyncEntityKey, item: any): any {
  if (!item || typeof item !== 'object') return item;
  if (entityKey === 'users') {
    const copy = { ...item };
    // Preserve stable comparison while ignoring session-only or volatile lastLogin jitter
    delete copy.lastLogin;
    return copy;
  }
  return item;
}

const ENTITY_CONFIG: Array<{
  entityKey: SyncEntityKey;
  moduleKey: SyncModuleGroupKey;
  tombstoneKey: string;
}> = [
  { entityKey: 'products', moduleKey: 'products', tombstoneKey: 'products' },
  { entityKey: 'invoices', moduleKey: 'invoices', tombstoneKey: 'invoices' },
  { entityKey: 'purchaseInvoices', moduleKey: 'purchaseInvoices', tombstoneKey: 'purchaseInvoices' },
  { entityKey: 'inboundReceipts', moduleKey: 'purchaseInvoices', tombstoneKey: 'inboundReceipts' },
  { entityKey: 'customers', moduleKey: 'customers', tombstoneKey: 'customers' },
  { entityKey: 'customerTransactions', moduleKey: 'customers', tombstoneKey: 'customerTransactions' },
  { entityKey: 'movements', moduleKey: 'movements', tombstoneKey: 'movements' },
  { entityKey: 'directTransfers', moduleKey: 'movements', tombstoneKey: 'directTransfers' },
  { entityKey: 'savedVehicles', moduleKey: 'movements', tombstoneKey: 'savedVehicles' },
  { entityKey: 'users', moduleKey: 'users', tombstoneKey: 'users' },
];

const MODULE_TITLES: Record<SyncModuleGroupKey, string> = {
  products: 'کالاها، موجودی انبار و دسته‌بندی‌ها',
  invoices: 'فاکتورهای فروش، پیش‌فاکتورها و حواله‌های خروج',
  purchaseInvoices: 'فاکتورهای خرید، خدمات و رسیدهای ورود',
  customers: 'مشتریان و تراکنش‌های مالی',
  movements: 'کاردکس گردش انبار، حواله‌های امانی و ناوگان',
  users: 'کاربران و سطوح دسترسی',
  settings: 'تنظیمات عمومی فروشگاه، انبارها و قالب چاپ',
};

export function compareServerDatabases(
  localDb: any,
  remoteDb: any,
  options: {
    localChecksum: string;
    remoteChecksum: string;
    remoteSource: 'peer_server' | 'uploaded_file';
    peerName?: string;
    peerUrl?: string;
    maxSamples?: number;
  }
): ServerCompareSummary {
  const maxSamples = typeof options.maxSamples === 'number' ? options.maxSamples : 180;
  const moduleMap = new Map<SyncModuleGroupKey, ModuleDiffSummary>();
  const moduleOrder: SyncModuleGroupKey[] = [
    'products',
    'invoices',
    'purchaseInvoices',
    'customers',
    'movements',
    'users',
    'settings',
  ];

  for (const modKey of moduleOrder) {
    moduleMap.set(modKey, {
      moduleKey: modKey,
      title: MODULE_TITLES[modKey],
      localCount: 0,
      remoteCount: 0,
      identicalCount: 0,
      onlyLocalCount: 0,
      onlyRemoteCount: 0,
      bothModifiedCount: 0,
      deletedLocalCount: 0,
      deletedRemoteCount: 0,
    });
  }

  const allSamples: DiffItemPreview[] = [];
  let truncatedSamplesCount = 0;
  const pushSample = (sample: DiffItemPreview) => {
    if (allSamples.length < maxSamples) {
      allSamples.push(sample);
    } else {
      truncatedSamplesCount++;
    }
  };

  const localTombs = localDb?.tombstones || {};
  const remoteTombs = remoteDb?.tombstones || {};

  const totals = {
    onlyLocal: 0,
    onlyRemote: 0,
    bothModified: 0,
    deletedLocal: 0,
    deletedRemote: 0,
    identical: 0,
  };

  for (const cfg of ENTITY_CONFIG) {
    const modSummary = moduleMap.get(cfg.moduleKey)!;
    const localArr = Array.isArray(localDb?.[cfg.entityKey]) ? localDb[cfg.entityKey] : [];
    const remoteArr = Array.isArray(remoteDb?.[cfg.entityKey]) ? remoteDb[cfg.entityKey] : [];

    const localTombSet = new Set<string>(
      (Array.isArray(localTombs?.[cfg.tombstoneKey]) ? localTombs[cfg.tombstoneKey] : []).map(String)
    );
    const remoteTombSet = new Set<string>(
      (Array.isArray(remoteTombs?.[cfg.tombstoneKey]) ? remoteTombs[cfg.tombstoneKey] : []).map(String)
    );

    const localMap = new Map<string, any>();
    for (const item of localArr) {
      if (item && item.id) localMap.set(String(item.id), item);
    }

    const remoteMap = new Map<string, any>();
    for (const item of remoteArr) {
      if (item && item.id) remoteMap.set(String(item.id), item);
    }

    modSummary.localCount += localMap.size;
    modSummary.remoteCount += remoteMap.size;

    const allIds = new Set<string>([...localMap.keys(), ...remoteMap.keys()]);

    for (const id of allIds) {
      const loc = localMap.get(id);
      const rem = remoteMap.get(id);

      if (loc && rem) {
        const locNorm = canonicalJson(getComparableClone(cfg.entityKey, loc));
        const remNorm = canonicalJson(getComparableClone(cfg.entityKey, rem));
        if (locNorm === remNorm) {
          modSummary.identicalCount++;
          totals.identical++;
        } else {
          modSummary.bothModifiedCount++;
          totals.bothModified++;
          const locTs = getEntityTimestampMs(loc);
          const remTs = getEntityTimestampMs(rem);
          const descLoc = describeEntity(cfg.entityKey, loc);
          const descRem = describeEntity(cfg.entityKey, rem);
          pushSample({
            id,
            entityKey: cfg.entityKey,
            moduleKey: cfg.moduleKey,
            status: 'both_modified',
            label: descLoc.label || descRem.label,
            localSummary: descLoc.summary,
            remoteSummary: descRem.summary,
            localUpdatedAt: loc.updatedAt || loc.createdAt,
            remoteUpdatedAt: rem.updatedAt || rem.createdAt,
            recommendedWinner: remTs > locTs ? 'remote' : 'local',
          });
        }
      } else if (loc && !rem) {
        const descLoc = describeEntity(cfg.entityKey, loc);
        if (remoteTombSet.has(id)) {
          modSummary.deletedRemoteCount++;
          totals.deletedRemote++;
          pushSample({
            id,
            entityKey: cfg.entityKey,
            moduleKey: cfg.moduleKey,
            status: 'deleted_remote',
            label: descLoc.label,
            localSummary: descLoc.summary,
            remoteSummary: 'در سرور مقابل حذف شده است',
            localUpdatedAt: loc.updatedAt || loc.createdAt,
            recommendedWinner: 'remote',
          });
        } else {
          modSummary.onlyLocalCount++;
          totals.onlyLocal++;
          pushSample({
            id,
            entityKey: cfg.entityKey,
            moduleKey: cfg.moduleKey,
            status: 'only_local',
            label: descLoc.label,
            localSummary: descLoc.summary,
            remoteSummary: 'در سرور مقابل وجود ندارد',
            localUpdatedAt: loc.updatedAt || loc.createdAt,
            recommendedWinner: 'local',
          });
        }
      } else if (!loc && rem) {
        const descRem = describeEntity(cfg.entityKey, rem);
        if (localTombSet.has(id)) {
          modSummary.deletedLocalCount++;
          totals.deletedLocal++;
          pushSample({
            id,
            entityKey: cfg.entityKey,
            moduleKey: cfg.moduleKey,
            status: 'deleted_local',
            label: descRem.label,
            localSummary: 'در این سرور حذف شده است',
            remoteSummary: descRem.summary,
            remoteUpdatedAt: rem.updatedAt || rem.createdAt,
            recommendedWinner: 'local',
          });
        } else {
          modSummary.onlyRemoteCount++;
          totals.onlyRemote++;
          pushSample({
            id,
            entityKey: cfg.entityKey,
            moduleKey: cfg.moduleKey,
            status: 'only_remote',
            label: descRem.label,
            localSummary: 'در این سرور وجود ندارد',
            remoteSummary: descRem.summary,
            remoteUpdatedAt: rem.updatedAt || rem.createdAt,
            recommendedWinner: 'remote',
          });
        }
      }
    }
  }

  // Compare categories inside products module
  const prodMod = moduleMap.get('products')!;
  const localCats = new Map<string, string>();
  for (const c of Array.isArray(localDb?.categories) ? localDb.categories : []) {
    const k = normalizeCategoryKey(c);
    if (k) localCats.set(k, String(c));
  }
  const remoteCats = new Map<string, string>();
  for (const c of Array.isArray(remoteDb?.categories) ? remoteDb.categories : []) {
    const k = normalizeCategoryKey(c);
    if (k) remoteCats.set(k, String(c));
  }
  const catsOnlyLocal: string[] = [];
  const catsOnlyRemote: string[] = [];
  for (const [k, v] of localCats.entries()) {
    if (!remoteCats.has(k)) catsOnlyLocal.push(v);
  }
  for (const [k, v] of remoteCats.entries()) {
    if (!localCats.has(k)) catsOnlyRemote.push(v);
  }
  prodMod.categoriesOnlyLocal = catsOnlyLocal;
  prodMod.categoriesOnlyRemote = catsOnlyRemote;

  // Compare settings (excluding server-local peer configuration & volatile updatedAt)
  const settingsMod = moduleMap.get('settings')!;
  const locSettings = stripPeerSecretsFromSettings(localDb?.settings || {});
  const remSettings = stripPeerSecretsFromSettings(remoteDb?.settings || {});
  delete locSettings.updatedAt;
  delete remSettings.updatedAt;
  const settingsEqual = canonicalJson(locSettings) === canonicalJson(remSettings);
  settingsMod.localCount = Array.isArray(locSettings.warehouses) ? locSettings.warehouses.length : 1;
  settingsMod.remoteCount = Array.isArray(remSettings.warehouses) ? remSettings.warehouses.length : 1;
  settingsMod.settingsChanged = !settingsEqual;
  if (settingsEqual) {
    settingsMod.identicalCount = 1;
  } else {
    settingsMod.bothModifiedCount = 1;
  }

  const areIdentical =
    totals.onlyLocal === 0 &&
    totals.onlyRemote === 0 &&
    totals.bothModified === 0 &&
    totals.deletedLocal === 0 &&
    totals.deletedRemote === 0 &&
    catsOnlyLocal.length === 0 &&
    catsOnlyRemote.length === 0 &&
    settingsEqual;

  return {
    localMeta: {
      storeName: String(localDb?.settings?.storeName || ''),
      serverRoleLabel: localDb?.settings?.serverRoleLabel === 'standby' ? 'standby' : 'primary',
      revision: typeof localDb?.revision === 'number' ? localDb.revision : 1,
      updatedAt: String(localDb?.updatedAt || ''),
      checksum: options.localChecksum,
    },
    remoteMeta: {
      storeName: String(remoteDb?.settings?.storeName || ''),
      serverRoleLabel: remoteDb?.settings?.serverRoleLabel === 'standby' ? 'standby' : 'primary',
      revision: typeof remoteDb?.revision === 'number' ? remoteDb.revision : 1,
      updatedAt: String(remoteDb?.updatedAt || ''),
      checksum: options.remoteChecksum,
      source: options.remoteSource,
      peerName: options.peerName,
      peerUrl: options.peerUrl,
    },
    areIdentical,
    totals,
    modules: moduleOrder.map((k) => moduleMap.get(k)!),
    samples: allSamples,
    truncatedSamplesCount,
  };
}

export function buildMergedDatabaseState(
  localDb: any,
  remoteDb: any,
  options: {
    selectedModules?: SyncModuleGroupKey[];
    conflictStrategy: ConflictResolutionStrategy;
    tombstonePolicy: TombstonePolicy;
  }
): any {
  const allModules: SyncModuleGroupKey[] = [
    'products',
    'invoices',
    'purchaseInvoices',
    'customers',
    'movements',
    'users',
    'settings',
  ];
  const activeModules = new Set<SyncModuleGroupKey>(
    Array.isArray(options.selectedModules) && options.selectedModules.length > 0
      ? options.selectedModules
      : allModules
  );

  const merged: any = {
    ...localDb,
    tombstones: { ...(localDb?.tombstones || {}) },
  };

  const localTombs = localDb?.tombstones || {};
  const remoteTombs = remoteDb?.tombstones || {};

  for (const cfg of ENTITY_CONFIG) {
    if (!activeModules.has(cfg.moduleKey)) {
      continue;
    }

    const localArr = Array.isArray(localDb?.[cfg.entityKey]) ? localDb[cfg.entityKey] : [];
    const remoteArr = Array.isArray(remoteDb?.[cfg.entityKey]) ? remoteDb[cfg.entityKey] : [];

    const localTombSet = new Set<string>(
      (Array.isArray(localTombs?.[cfg.tombstoneKey]) ? localTombs[cfg.tombstoneKey] : []).map(String)
    );
    const remoteTombSet = new Set<string>(
      (Array.isArray(remoteTombs?.[cfg.tombstoneKey]) ? remoteTombs[cfg.tombstoneKey] : []).map(String)
    );

    const localMap = new Map<string, any>();
    for (const item of localArr) {
      if (item && item.id) localMap.set(String(item.id), item);
    }
    const remoteMap = new Map<string, any>();
    for (const item of remoteArr) {
      if (item && item.id) remoteMap.set(String(item.id), item);
    }

    const allIds = new Set<string>([...localMap.keys(), ...remoteMap.keys()]);
    const resultList: any[] = [];
    const resultTombSet = new Set<string>();

    for (const id of localTombSet) resultTombSet.add(id);
    for (const id of remoteTombSet) resultTombSet.add(id);

    for (const id of allIds) {
      const loc = localMap.get(id);
      const rem = remoteMap.get(id);

      if (loc && rem) {
        const locNorm = canonicalJson(getComparableClone(cfg.entityKey, loc));
        const remNorm = canonicalJson(getComparableClone(cfg.entityKey, rem));
        if (locNorm === remNorm) {
          resultList.push(loc);
        } else if (options.conflictStrategy === 'local_wins') {
          resultList.push(loc);
        } else if (options.conflictStrategy === 'remote_wins') {
          resultList.push(rem);
        } else {
          // newer_wins
          const locTs = getEntityTimestampMs(loc);
          const remTs = getEntityTimestampMs(rem);
          resultList.push(remTs > locTs ? rem : loc);
        }
        resultTombSet.delete(id);
      } else if (loc && !rem) {
        const deletedInRemote = remoteTombSet.has(id);
        if (deletedInRemote && options.tombstonePolicy === 'respect_deletions' && options.conflictStrategy !== 'local_wins') {
          resultTombSet.add(id);
        } else {
          resultList.push(loc);
          resultTombSet.delete(id);
        }
      } else if (!loc && rem) {
        const deletedInLocal = localTombSet.has(id);
        if (deletedInLocal && options.tombstonePolicy === 'respect_deletions' && options.conflictStrategy !== 'remote_wins') {
          resultTombSet.add(id);
        } else {
          resultList.push(rem);
          resultTombSet.delete(id);
        }
      }
    }

    merged[cfg.entityKey] = resultList;
    merged.tombstones[cfg.tombstoneKey] = Array.from(resultTombSet).slice(-2000);
  }

  // Merge categories when products module is selected
  if (activeModules.has('products')) {
    const catMap = new Map<string, string>();
    const addCat = (c: any) => {
      const clean = String(c || '').trim();
      const k = normalizeCategoryKey(clean);
      if (k && !catMap.has(k)) catMap.set(k, clean);
    };
    const catTombs = new Set<string>([
      ...(Array.isArray(localTombs?.categories) ? localTombs.categories : []).map(normalizeCategoryKey),
      ...(Array.isArray(remoteTombs?.categories) ? remoteTombs.categories : []).map(normalizeCategoryKey),
    ]);

    for (const c of Array.isArray(localDb?.categories) ? localDb.categories : []) {
      const k = normalizeCategoryKey(c);
      if (options.tombstonePolicy === 'respect_deletions' && catTombs.has(k) && k !== 'عمومی') continue;
      addCat(c);
    }
    for (const c of Array.isArray(remoteDb?.categories) ? remoteDb.categories : []) {
      const k = normalizeCategoryKey(c);
      if (options.tombstonePolicy === 'respect_deletions' && catTombs.has(k) && k !== 'عمومی') continue;
      addCat(c);
    }
    if (!catMap.has(normalizeCategoryKey('عمومی'))) {
      catMap.set(normalizeCategoryKey('عمومی'), 'عمومی');
    }
    merged.categories = Array.from(catMap.values());
  }

  // Merge exitSlipLogs when invoices module is selected
  if (activeModules.has('invoices')) {
    const locLogs = (localDb?.exitSlipLogs && typeof localDb.exitSlipLogs === 'object') ? localDb.exitSlipLogs : {};
    const remLogs = (remoteDb?.exitSlipLogs && typeof remoteDb.exitSlipLogs === 'object') ? remoteDb.exitSlipLogs : {};
    const combinedLogs: Record<string, any> = { ...locLogs };
    for (const [invId, log] of Object.entries(remLogs)) {
      const existing = combinedLogs[invId];
      if (!existing) {
        combinedLogs[invId] = log;
      } else if (options.conflictStrategy === 'remote_wins') {
        combinedLogs[invId] = log;
      } else if (options.conflictStrategy === 'newer_wins') {
        const locCount = Number((existing as any)?.printCount || 0);
        const remCount = Number((log as any)?.printCount || 0);
        if (remCount > locCount) {
          combinedLogs[invId] = log;
        }
      }
    }
    merged.exitSlipLogs = combinedLogs;
  }

  // Merge settings when settings module is selected (never overwrite local peer identity/secret)
  if (activeModules.has('settings') && remoteDb?.settings && typeof remoteDb.settings === 'object') {
    const locSettings = localDb?.settings || {};
    const remSettingsClean = stripPeerSecretsFromSettings(remoteDb.settings);
    const locTs = getEntityTimestampMs(locSettings);
    const remTs = getEntityTimestampMs(remoteDb.settings);

    const pickRemote =
      options.conflictStrategy === 'remote_wins' ||
      (options.conflictStrategy === 'newer_wins' && remTs > locTs);

    if (pickRemote) {
      merged.settings = preserveLocalPeerSettings(
        {
          ...stripPeerSecretsFromSettings(locSettings),
          ...remSettingsClean,
          updatedAt: new Date().toISOString(),
        },
        locSettings
      );
    }
  }

  merged.deletedInvoiceIds = Array.isArray(merged.tombstones?.invoices) ? merged.tombstones.invoices : [];

  const locRev = typeof localDb?.revision === 'number' ? localDb.revision : 1;
  const remRev = typeof remoteDb?.revision === 'number' ? remoteDb.revision : 1;
  merged.revision = Math.max(locRev, remRev) + 5;
  merged.updatedAt = new Date().toISOString();

  return merged;
}
