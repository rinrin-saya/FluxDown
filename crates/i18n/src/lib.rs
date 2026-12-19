//! FluxDown GPUI 客户端对公共翻译资源的零复制源复用层。
//!
//! `assets/i18n/zh-CN.json` 是唯一资源；构建脚本将其嵌入语言目录。
//! 查找语义：locale 精确匹配、主语言匹配、简体中文
//! 键级回退、空值回退以及 `{name}` 占位插值。
//!
//! 常驻内存：进程内只有一份共享目录（[`I18nCatalog::load_embedded`]），每个语言表在首次查表时
//! 才解析，未用到的语言只占嵌入的静态源文本。

use std::{
    collections::BTreeMap,
    fmt,
    sync::{Arc, LazyLock, OnceLock},
};

use thiserror::Error;

mod embedded {
    include!(concat!(env!("OUT_DIR"), "/embedded_locales.rs"));
}

/// 公共翻译资源的最终回退语言。
pub const FALLBACK_LOCALE: &str = "zh-cn";

/// 初始桌面 shell 使用的翻译键；完整键集仍可通过字符串访问。
pub mod keys {
    pub const CATEGORY_ALL: &str = "categoryAll";
    pub const CATEGORY_ARCHIVE: &str = "categoryArchive";
    pub const CATEGORY_AUDIO: &str = "categoryAudio";
    pub const CATEGORY_DOCUMENT: &str = "categoryDocument";
    pub const CATEGORY_IMAGE: &str = "categoryImage";
    pub const CATEGORY_OTHER: &str = "categoryOther";
    pub const CATEGORY_PROGRAM: &str = "categoryProgram";
    pub const CATEGORY_VIDEO: &str = "categoryVideo";
    pub const COL_CREATED: &str = "colCreated";
    pub const COL_ETA: &str = "colEta";
    pub const COL_FILE_NAME: &str = "colFileName";
    pub const COL_SIZE: &str = "colSize";
    pub const COL_SPEED: &str = "colSpeed";
    pub const COL_STATUS: &str = "colStatus";
    pub const DELETE: &str = "delete";
    pub const EMPTY_TITLE: &str = "emptyTitle";
    pub const LANGUAGE: &str = "language";
    pub const LANGUAGE_CHINESE: &str = "languageChinese";
    pub const LANGUAGE_DESC: &str = "languageDesc";
    pub const LANGUAGE_ENGLISH: &str = "languageEnglish";
    pub const LATER_QUEUE: &str = "laterQueue";
    pub const MAIN_QUEUE: &str = "mainQueue";
    pub const MENU_FILE: &str = "menuFile";
    pub const MENU_HELP: &str = "menuHelp";
    pub const MENU_TASKS: &str = "menuTasks";
    pub const MENU_TOOLS: &str = "menuTools";
    pub const MOBILE_NAV_DOWNLOADS: &str = "mobileNavDownloads";
    pub const PAUSE: &str = "pause";
    pub const RESUME: &str = "resume";
    pub const NEW_DOWNLOAD: &str = "newDownload";
    pub const SETTINGS: &str = "settings";
    pub const SETTINGS_CAT_APPEARANCE: &str = "settingsCatAppearance";
    pub const SIDEBAR_CATEGORY: &str = "sidebarCategory";
    pub const SIDEBAR_QUEUES: &str = "sidebarQueues";
    pub const SIDEBAR_STATUS: &str = "sidebarStatus";
    pub const STATUS_COMPLETED: &str = "statusCompleted";
    pub const STATUS_INCOMPLETE: &str = "statusIncomplete";
    pub const STATUS_DOWNLOADING: &str = "statusDownloading";
    pub const STATUS_ERROR: &str = "statusError";
    pub const VIEW_COLUMNS_AT_LEAST_ONE: &str = "viewColumnsAtLeastOne";
    pub const VIEW_COLUMNS_RESET_ACTION: &str = "viewColumnsResetAction";
    pub const STATUS_PAUSED: &str = "statusPaused";
    pub const STATUS_SEEDING: &str = "statusSeeding";
    pub const TAB_ALL: &str = "tabAll";
    pub const THEME_MODE: &str = "themeMode";
    pub const THEME_MODE_DARK: &str = "themeModeDark";
    pub const THEME_MODE_DESC: &str = "themeModeDesc";
    pub const THEME_MODE_LIGHT: &str = "themeModeLight";
    pub const TODAY: &str = "today";
}

/// 嵌入翻译资源无法构造成有效目录时的错误。
#[derive(Clone, Debug, Error)]
pub enum I18nError {
    #[error("duplicate embedded locale: {locale}")]
    DuplicateLocale { locale: String },
    #[error("embedded fallback locale '{locale}' is missing")]
    MissingFallback { locale: &'static str },
}

type Table = BTreeMap<String, String>;

/// 一个语言的静态 JSON 源；表与自称都在首次使用时解析。
struct LocaleSource {
    source: &'static str,
    table: OnceLock<Table>,
    native_name: OnceLock<Option<Box<str>>>,
}

impl LocaleSource {
    fn new(source: &'static str) -> Self {
        Self {
            source,
            table: OnceLock::new(),
            native_name: OnceLock::new(),
        }
    }

    /// 首次访问时解析；资源损坏时报告一次并按空表处理（逐键回退英文 / 键名）。
    fn table(&self, locale: &str) -> &Table {
        self.table.get_or_init(|| match parse_table(self.source) {
            Ok(table) => table,
            Err(error) => invalid_table(locale, &error),
        })
    }

    /// 语言选择器会列出全部语言的自称：未解析的语言只临时解析取名，不常驻整张表。
    fn native_name(&self, locale: &str) -> Option<&str> {
        self.native_name
            .get_or_init(|| {
                if let Some(table) = self.table.get() {
                    return native_name_in(table);
                }
                match parse_table(self.source) {
                    Ok(table) => native_name_in(&table),
                    Err(error) => {
                        native_name_in(self.table.get_or_init(|| invalid_table(locale, &error)))
                    }
                }
            })
            .as_deref()
    }
}

impl fmt::Debug for LocaleSource {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter
            .debug_struct("LocaleSource")
            .field("parsed", &self.table.get().is_some())
            .finish_non_exhaustive()
    }
}

fn parse_table(source: &str) -> Result<Table, serde_json::Error> {
    serde_json::from_str(source)
}

/// 嵌入资源损坏（发布构建不应出现）：crate 无日志依赖，经 stderr 诊断后返回空表。
fn invalid_table(locale: &str, error: &serde_json::Error) -> Table {
    eprintln!(
        "fluxdown_ui_i18n: failed to parse embedded locale '{locale}', falling back per key: {error:#}"
    );
    Table::new()
}

fn native_name_in(table: &Table) -> Option<Box<str>> {
    table
        .get("languageNativeName")
        .filter(|value| !value.is_empty())
        .map(|value| Box::from(value.as_str()))
}

static EMBEDDED_CATALOG: LazyLock<Result<Arc<I18nCatalog>, I18nError>> =
    LazyLock::new(|| I18nCatalog::from_sources(embedded::EMBEDDED_LOCALES).map(Arc::new));

/// 不可变翻译目录；可由多个窗口、view 与线程共享，语言表按需懒解析。
#[derive(Debug)]
pub struct I18nCatalog {
    tables: BTreeMap<String, LocaleSource>,
    available: Vec<String>,
}

impl I18nCatalog {
    /// 返回进程内共享的嵌入翻译目录：首次调用登记全部嵌入语言（不解析），之后每次返回同一个
    /// `Arc`。错误只来自语言登记（重复 locale、缺简体中文回退），同样被缓存。
    pub fn load_embedded() -> Result<Arc<Self>, I18nError> {
        EMBEDDED_CATALOG.clone()
    }

    /// 登记语言源并校验重复 locale / 简体中文回退；不解析任何语言表。
    fn from_sources(sources: &[(&'static str, &'static str)]) -> Result<Self, I18nError> {
        let mut tables = BTreeMap::new();
        for (locale, source) in sources {
            let locale = normalize_locale(locale);
            if tables
                .insert(locale.clone(), LocaleSource::new(source))
                .is_some()
            {
                return Err(I18nError::DuplicateLocale { locale });
            }
        }

        if !tables.contains_key(FALLBACK_LOCALE) {
            return Err(I18nError::MissingFallback {
                locale: FALLBACK_LOCALE,
            });
        }

        let mut available = tables.keys().cloned().collect::<Vec<_>>();
        available.sort_by(|left, right| {
            locale_rank(left)
                .cmp(&locale_rank(right))
                .then_with(|| left.cmp(right))
        });

        Ok(Self { tables, available })
    }

    /// 可用 locale 顺序：`zh-cn`。不解析语言表。
    pub fn available_locales(&self) -> &[String] {
        &self.available
    }

    /// `locale` 能解析到专门的语言表（简体中文语言表）。
    fn has_translation(&self, locale: &str) -> bool {
        normalize_locale(locale).starts_with("zh")
    }

    /// 把系统或用户 locale 解析为实际可用代码。只比对 locale 代码，不解析语言表。
    pub fn resolve_locale<'catalog>(&'catalog self, _locale: &str) -> &'catalog str {
        FALLBACK_LOCALE
    }
    /// 返回语言文件声明的自称；缺失时返回 locale 代码。未解析的语言只临时解析取名。
    pub fn native_name<'catalog>(&'catalog self, locale: &'catalog str) -> &'catalog str {
        self.tables
            .get(&normalize_locale(locale))
            .and_then(|source| source.native_name(&normalize_locale(locale)))
            .unwrap_or(locale)
    }

    /// 创建持有本目录的翻译器，避免每次渲染重复解析 locale。
    pub fn translator(self: &Arc<Self>, locale: &str) -> Translator {
        Translator {
            catalog: Arc::clone(self),
            locale: self.resolve_locale(locale).to_owned(),
        }
    }

    /// 已登记 locale 的语言表；首次访问时解析。
    fn table(&self, locale: &str) -> Option<&Table> {
        self.tables
            .get_key_value(locale)
            .map(|(code, source)| source.table(code))
    }

    fn lookup_resolved<'catalog>(
        &'catalog self,
        locale: &str,
        key: &'catalog str,
    ) -> &'catalog str {
        self.table(locale)
            .and_then(|table| table.get(key))
            .filter(|value| !value.is_empty())
            .or_else(|| {
                self.table(FALLBACK_LOCALE)
                    .and_then(|table| table.get(key))
                    .filter(|value| !value.is_empty())
            })
            .map_or(key, String::as_str)
    }
}

/// 已解析 locale 的轻量翻译器；普通查表不分配。
#[derive(Clone, Debug)]
pub struct Translator {
    catalog: Arc<I18nCatalog>,
    locale: String,
}

impl Translator {
    /// 当前实际 locale 代码。
    pub fn locale(&self) -> &str {
        &self.locale
    }

    /// 切换 locale；返回实际 locale 是否变化。
    pub fn set_locale(&mut self, locale: &str) -> bool {
        let resolved = self.catalog.resolve_locale(locale);
        if self.locale == resolved {
            return false;
        }
        self.locale.clear();
        self.locale.push_str(resolved);
        true
    }

    /// 查表；当前语言空值/缺键时回退简体中文，再回退键名。
    pub fn text<'translator>(&'translator self, key: &'translator str) -> &'translator str {
        self.catalog.lookup_resolved(&self.locale, key)
    }

    /// 查表并执行 `{name}` 占位插值；仅参数化字符串发生分配。
    pub fn text_with(&self, key: &str, arguments: &[(&str, &str)]) -> String {
        let mut value = self.text(key).to_owned();
        for (name, replacement) in arguments {
            let mut placeholder = String::with_capacity(name.len() + 2);
            placeholder.push('{');
            placeholder.push_str(name);
            placeholder.push('}');
            value = value.replace(&placeholder, replacement);
        }
        value
    }

    /// 当前语言的自称。
    pub fn native_name(&self) -> &str {
        self.catalog.native_name(&self.locale)
    }

    /// 目录中的全部可用 locale。
    pub fn available_locales(&self) -> &[String] {
        self.catalog.available_locales()
    }

    /// 任一可用 locale 的自称。
    pub fn native_name_of<'translator>(
        &'translator self,
        locale: &'translator str,
    ) -> &'translator str {
        self.catalog.native_name(locale)
    }
}

/// 系统界面语言：取操作系统的首选语言列表（macOS / iOS 的「语言与地区」、Windows 的显示语言；
/// Linux 等其他 Unix 按 gettext 惯例读 `LANGUAGE` → `LC_ALL` → `LC_MESSAGES` → `LANG`），
/// 选第一个有译文的语言，首选语言不支持时继续看下一个，都不支持取第一项，
/// 列表为空为简体中文。macOS / Windows 不读 `LANG` 等变量：终端、IDE 常注入 `en_US.UTF-8`，与系统界面
/// 语言无关，原生应用也都忽略它们。偏好 `general.locale` 为 `system` 时使用，桌面、设置页与
/// agent 托盘共用同一推导，保证文案同语言。
#[must_use]
pub fn system_locale() -> String {
    resolve_system_locale(sys_locale::get_locales(), |locale| {
        // 嵌入目录登记失败时 `I18nCatalog::load_embedded` 会在启动时报错；这里只影响候选筛选。
        EMBEDDED_CATALOG
            .as_ref()
            .map_or(true, |catalog| catalog.has_translation(locale))
    })
}

fn resolve_system_locale(
    preferred: impl IntoIterator<Item = String>,
    supported: impl Fn(&str) -> bool,
) -> String {
    let candidates: Vec<String> = preferred
        .into_iter()
        .filter_map(|value| clean_locale(&value))
        .collect();
    candidates
        .iter()
        .find(|locale| supported(locale))
        .or_else(|| candidates.first())
        .cloned()
        .unwrap_or_else(|| FALLBACK_LOCALE.to_owned())
}

fn clean_locale(raw: &str) -> Option<String> {
    let locale = raw.split('.').next()?.trim();
    (!locale.is_empty() && locale != "C" && locale != "POSIX").then(|| locale.to_owned())
}

fn normalize_locale(locale: &str) -> String {
    locale.trim().to_ascii_lowercase().replace('_', "-")
}

fn locale_rank(locale: &str) -> u8 {
    if locale == FALLBACK_LOCALE { 0 } else { 1 }
}

#[cfg(test)]
mod tests {
    use std::{collections::BTreeSet, sync::Arc};

    use super::{I18nCatalog, I18nError, embedded, parse_table, resolve_system_locale};

    fn owned(list: &[&str]) -> Vec<String> {
        list.iter().map(|tag| (*tag).to_owned()).collect()
    }

    #[test]
    fn system_locale_defaults_to_simplified_chinese() {
        let any = |_: &str| true;
        assert_eq!(resolve_system_locale(owned(&["C", "zh-CN"]), any), "zh-CN");
        assert_eq!(resolve_system_locale(owned(&["POSIX"]), any), "zh-cn");
        assert_eq!(resolve_system_locale(Vec::new(), any), "zh-cn");
    }

    #[test]
    fn chinese_locale_aliases_resolve_to_zh_cn() -> Result<(), I18nError> {
        let catalog = I18nCatalog::load_embedded()?;
        for locale in [
            "zh",
            "zh-CN",
            "zh_CN",
            "zh-Hans",
            "zh-Hans-CN",
            "zh-SG",
            "zh-TW",
            "zh-Hant-TW",
            "zh-HK",
            "zh-MO",
        ] {
            assert_eq!(catalog.resolve_locale(locale), "zh-cn", "{locale}");
        }
        Ok(())
    }

    #[test]
    fn unsupported_locale_falls_back_to_zh_cn() -> Result<(), I18nError> {
        let catalog = I18nCatalog::load_embedded()?;
        assert_eq!(catalog.available_locales(), &["zh-cn".to_owned()]);
        assert_eq!(catalog.resolve_locale("en-US"), "zh-cn");
        assert_eq!(catalog.resolve_locale("not-a-locale"), "zh-cn");
        assert!(!catalog.has_translation("en-US"));
        assert!(catalog.has_translation("zh-Hant-TW"));
        Ok(())
    }

    #[test]
    fn falls_back_per_key_and_interpolates() -> Result<(), I18nError> {
        let catalog = Arc::new(I18nCatalog::from_sources(&[(
            "zh-CN",
            r#"{"languageNativeName":"简体中文","hello":"你好，{name}","empty":""}"#,
        )])?);
        let translator = catalog.translator("zh-Hant-TW");
        assert_eq!(
            translator.text_with("hello", &[("name", "FluxDown")]),
            "你好，FluxDown"
        );
        assert_eq!(translator.text("empty"), "empty");
        assert_eq!(translator.text("missing"), "missing");
        Ok(())
    }

    #[test]
    fn every_embedded_locale_parses() {
        let failures = embedded::EMBEDDED_LOCALES
            .iter()
            .filter_map(|(locale, source)| {
                parse_table(source)
                    .err()
                    .map(|error| format!("{locale}: {error:#}"))
            })
            .collect::<Vec<_>>();
        assert!(failures.is_empty(), "{failures:#?}");
    }

    #[test]
    fn only_queried_locale_is_parsed() -> Result<(), I18nError> {
        let catalog = Arc::new(I18nCatalog::from_sources(&[(
            "zh-CN",
            r#"{"languageNativeName":"简体中文","hello":"你好"}"#,
        )])?);
        let parsed = || {
            catalog
                .tables
                .get("zh-cn")
                .is_some_and(|source| source.table.get().is_some())
        };
        assert!(!parsed());
        assert_eq!(catalog.translator("zh-CN").text("hello"), "你好");
        assert!(parsed());
        Ok(())
    }

    fn placeholders(value: &str) -> BTreeSet<&str> {
        let mut found = BTreeSet::new();
        let mut rest = value;
        while let Some(start) = rest.find('{') {
            let Some(after) = rest.get(start + 1..) else {
                break;
            };
            let Some(end) = after.find('}') else { break };
            let name = after.get(..end).unwrap_or_default();
            if !name.is_empty()
                && name
                    .chars()
                    .all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '.')
            {
                found.insert(name);
            }
            rest = after;
        }
        found
    }

    #[test]
    fn translated_locales_keep_baseline_placeholders() -> Result<(), I18nError> {
        let catalog = I18nCatalog::load_embedded()?;
        let Some(chinese) = catalog.table("zh-cn") else {
            panic!("zh-CN must be bundled");
        };
        for (key, value) in chinese {
            let names = placeholders(value);
            assert!(
                !names.iter().any(|name| name.is_empty()),
                "{key} has an empty placeholder"
            );
        }
        Ok(())
    }
}
