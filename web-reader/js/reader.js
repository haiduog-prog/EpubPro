/**
 * Trình điều khiển đọc sách chính (EpubPro Web Reader Controller)
 * Đã loại bỏ toàn bộ dữ liệu demo/sách mẫu.
 * Hỗ trợ:
 * - Lưu trữ sách cá nhân và Lịch sử đọc qua IndexedDB + LocalStorage (Chuẩn ReadingHistoryRecord Android)
 * - HTML Paragraph Chunking & Highlight Synchronization (.tts-active-paragraph)
 * - TtsMiniPlayerBar & TtsAudioPlayerScreen Full Player với Soundwave Visualizer
 * - Quản lý tốc độ, giọng đọc Tiếng Việt, Sleep Timer (Hẹn giờ tắt)
 * - CSS Multi-Column Pagination & Vertical Scroll
 * - Kệ Sách Cá Nhân & Quản lý Lịch sử Đọc (Reading History)
 */

/**
 * Tính phần trăm tiến độ cả sách.
 *
 * @param {number} chapterIndex Chỉ số chương (từ 0).
 * @param {number} chapterCount Tổng số chương.
 * @param {number} within Tiến độ trong chương, từ 0 đến 1.
 * @returns {number} Phần trăm từ 0 đến 100 (số thực).
 */
function computeProgressPercent(chapterIndex, chapterCount, within) {
  if (!chapterCount) return 0;
  return Math.min(100, Math.max(0, ((chapterIndex + within) / chapterCount) * 100));
}

/**
 * Nghịch đảo của computeProgressPercent: từ phần trăm ra chương và vị trí trong chương.
 *
 * @param {number} percent Phần trăm từ 0 đến 100.
 * @param {number} chapterCount Tổng số chương.
 * @returns {{chapter: number, within: number}} Chỉ số chương và tiến độ trong chương (0 đến 1).
 */
function percentToPosition(percent, chapterCount) {
  const total = (Math.min(100, Math.max(0, percent)) / 100) * chapterCount;
  const chapter = Math.min(Math.max(0, chapterCount - 1), Math.floor(total + 1e-9));
  return { chapter, within: Math.min(1, Math.max(0, total - chapter)) };
}

/**
 * Tách đoạn văn thành các câu ngắn để phát âm liên tục. Không làm mất phần đuôi không có dấu câu;
 * câu dài hơn giới hạn được tách tiếp theo từ.
 *
 * @param {string} text Đoạn văn bản đầy đủ.
 * @param {number} [maxChars] Độ dài tối đa mỗi câu.
 * @returns {Array<string>} Danh sách câu ngắn (rỗng nếu không có nội dung).
 */
function splitIntoSpeechParts(text, maxChars = 160) {
  const clean = (text || "").replace(/\s+/g, " ").trim();
  if (!clean) return [];
  if (clean.length <= maxChars) return [clean];

  const result = [];
  let buffer = "";
  const push = (piece) => {
    if (buffer && buffer.length + 1 + piece.length > maxChars) {
      result.push(buffer);
      buffer = "";
    }
    buffer = buffer ? `${buffer} ${piece}` : piece;
  };

  clean.split(/(?<=[.!?;…]["'”’»)\]]*) /).forEach(sentence => {
    if (sentence.length <= maxChars) {
      push(sentence);
      return;
    }
    sentence.split(" ").forEach(word => {
      for (let i = 0; i < word.length; i += maxChars) {
        push(word.slice(i, i + maxChars));
      }
    });
  });
  if (buffer) result.push(buffer);
  return result;
}

/**
 * Mã hóa ký tự đặc biệt trước khi chèn chuỗi vào innerHTML.
 *
 * @param {*} value Giá trị cần mã hóa.
 * @returns {string} Chuỗi an toàn cho HTML.
 */
function escapeHtml(value) {
  return String(value ?? "").replace(/[&<>"']/g, ch => (
    { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[ch]
  ));
}

/**
 * Đổi bản ghi lịch sử hoặc dấu trang thành vị trí cần mở.
 *
 * @param {Object} record Bản ghi có `charOffset` (mới) hoặc chỉ có `pageIndex` (cũ).
 *        Bản ghi mới còn có `anchorGap`/`anchorMode` (độ lệch so với chữ gần nhất, để không nhảy qua
 *        các trang ảnh) và `textless`/`within` (chương không có chữ).
 * @returns {{offset: number, gap: number|null, mode: string}|{within: number}|{page: number}} Vị trí đích.
 */
function positionFromRecord(record) {
  if (record.textless && typeof record.within === "number") return { within: record.within };
  if (typeof record.charOffset === "number") {
    return { offset: record.charOffset, gap: record.anchorGap ?? null, mode: record.anchorMode };
  }
  // Bản ghi cũ: số trang phụ thuộc bề rộng cột đã đổi, nên quy ra tỷ lệ trong chương
  return record.totalPagesInChapter > 1
    ? { within: Math.min(1, (record.pageIndex || 0) / (record.totalPagesInChapter - 1)) }
    : { page: record.pageIndex || 0 };
}

/**
 * Kiểm tra tệp vừa nhập có phải chính cuốn đã lưu (kể cả bản có thêm chương) hay chỉ trùng tên.
 * So chữ của tối đa 5 chương; sách ít chữ (truyện tranh) thì so thêm danh sách ảnh.
 *
 * @param {Object} saved Sách đang có trên kệ.
 * @param {Object} parsed Sách vừa phân tích.
 * @returns {boolean} true nếu chắc chắn là cùng một cuốn; không chắc thì trả false để không ghi đè.
 */
function isSameBook(saved, parsed) {
  if ((saved.sourceTitle || saved.title) !== parsed.title || saved.author !== parsed.author) return false;
  const chapters = saved.chapters || [];
  const parsedById = new Map(parsed.chapters.map(chapter => [chapter.id, chapter]));
  if (chapters.length === 0 || !chapters.every(chapter => chapter && parsedById.has(chapter.id))) return false;

  const textOf = chapter => window.sanitizeEpubFragment(chapter.content, chapter.path).textContent.replace(/\s+/g, "");
  const step = Math.max(1, Math.floor(chapters.length / 5));
  let compared = 0;
  for (let i = 0; i < chapters.length; i += step) {
    const text = textOf(chapters[i]);
    if (text !== textOf(parsedById.get(chapters[i].id))) return false;
    compared += text.length;
  }
  if (compared >= 200) return true;

  const paths = Object.keys(saved.resources || {});
  return paths.length > 0 && paths.every(path => (
    parsed.resources[path] && parsed.resources[path].size === saved.resources[path].size
  ));
}

const DEFAULT_COVER_GRADIENT = "linear-gradient(135deg, #4F46E5 0%, #06B6D4 100%)";

const TEXT_BLOCK_SELECTOR = "p,h1,h2,h3,h4,h5,h6,li,blockquote,div,section,article,aside,header,footer,nav,main,"
  + "td,th,dd,dt,dl,ul,ol,figure,figcaption,pre,table,thead,tbody,tfoot,tr,caption,address,center,details,summary,hr";

class EpubStorage {
  constructor() {
    this.dbName = "EpubPro_Web_DB";
    this.dbVersion = 1;
    this.db = null;
  }

  async init() {
    return new Promise((resolve) => {
      if (!window.indexedDB) {
        resolve(null);
        return;
      }
      const request = indexedDB.open(this.dbName, this.dbVersion);
      request.onupgradeneeded = (e) => {
        const db = e.target.result;
        if (!db.objectStoreNames.contains("books")) {
          db.createObjectStore("books", { keyPath: "id" });
        }
        if (!db.objectStoreNames.contains("history")) {
          db.createObjectStore("history", { keyPath: "bookTitle" });
        }
      };
      request.onsuccess = (e) => {
        this.db = e.target.result;
        this.db.onversionchange = () => {
          try { this.db.close(); } catch (err) {}
        };
        resolve(this.db);
      };
      request.onerror = (e) => {
        console.warn("Lỗi mở IndexedDB, fallback localStorage:", e);
        resolve(null);
      };
    });
  }

  async saveBook(book) {
    if (!this.db) return false;
    return new Promise((resolve) => {
      try {
        const tx = this.db.transaction("books", "readwrite");
        tx.objectStore("books").put(book);
        tx.oncomplete = () => resolve(true);
        tx.onerror = () => resolve(false);
        tx.onabort = () => resolve(false);
      } catch (e) {
        resolve(false);
      }
    });
  }

  async getBook(id) {
    if (!this.db) return null;
    return new Promise((resolve) => {
      try {
        const tx = this.db.transaction("books", "readonly");
        const req = tx.objectStore("books").get(id);
        req.onsuccess = () => resolve(req.result || null);
        req.onerror = () => resolve(null);
      } catch (e) {
        resolve(null);
      }
    });
  }

  async getAllBooks() {
    if (!this.db) return [];
    return new Promise((resolve) => {
      try {
        const tx = this.db.transaction("books", "readonly");
        const req = tx.objectStore("books").getAll();
        req.onsuccess = () => resolve(req.result || []);
        req.onerror = () => resolve([]);
      } catch (e) {
        resolve([]);
      }
    });
  }

  async deleteBook(id, bookTitle) {
    if (bookTitle) {
      this.deleteHistory(bookTitle);
    }
    if (!this.db) return false;
    return new Promise((resolve) => {
      try {
        const tx = this.db.transaction("books", "readwrite");
        tx.objectStore("books").delete(id);
        tx.oncomplete = () => resolve(true);
        tx.onerror = () => resolve(false);
        tx.onabort = () => resolve(false);
      } catch (e) {
        resolve(false);
      }
    });
  }

  getHistoryLocal() {
    const saved = localStorage.getItem("epubpro_reading_history");
    if (saved) {
      try {
        return JSON.parse(saved);
      } catch (e) {
        return [];
      }
    }
    return [];
  }

  async saveHistory(record) {
    // 1. Sao lưu localStorage
    try {
      const list = this.getHistoryLocal();
      const idx = list.findIndex(r => r.bookTitle === record.bookTitle);
      if (idx !== -1) {
        list[idx] = record;
      } else {
        list.unshift(record);
      }
      localStorage.setItem("epubpro_reading_history", JSON.stringify(list));
    } catch (e) {}

    // 2. Lưu IndexedDB
    if (!this.db) return;
    return new Promise((resolve) => {
      try {
        const tx = this.db.transaction("history", "readwrite");
        tx.objectStore("history").put(record);
        tx.oncomplete = () => resolve(true);
        tx.onerror = () => resolve(false);
        tx.onabort = () => resolve(false);
      } catch (e) {
        resolve(false);
      }
    });
  }

  async getHistory() {
    const local = this.getHistoryLocal();
    if (!this.db) return local;
    return new Promise((resolve) => {
      try {
        const tx = this.db.transaction("history", "readonly");
        const req = tx.objectStore("history").getAll();
        req.onsuccess = () => {
          const byTitle = new Map();
          (req.result || []).concat(local).forEach(item => {
            const known = byTitle.get(item.bookTitle);
            if (!known || (item.lastReadAt || 0) > (known.lastReadAt || 0)) {
              byTitle.set(item.bookTitle, item);
            }
          });
          resolve([...byTitle.values()].sort((a, b) => (b.lastReadAt || 0) - (a.lastReadAt || 0)));
        };
        req.onerror = () => resolve(local);
      } catch (e) {
        resolve(local);
      }
    });
  }

  deleteHistory(bookTitle) {
    try {
      let list = this.getHistoryLocal();
      list = list.filter(r => r.bookTitle !== bookTitle);
      localStorage.setItem("epubpro_reading_history", JSON.stringify(list));
    } catch (e) {}

    if (!this.db) return;
    try {
      const tx = this.db.transaction("history", "readwrite");
      tx.objectStore("history").delete(bookTitle);
    } catch (e) {}
  }

  async clearHistory() {
    localStorage.removeItem("epubpro_reading_history");
    if (!this.db) return;
    return new Promise((resolve) => {
      try {
        const tx = this.db.transaction("history", "readwrite");
        tx.objectStore("history").clear();
        tx.oncomplete = () => resolve(true);
        tx.onerror = () => resolve(false);
        tx.onabort = () => resolve(false);
      } catch (e) {
        resolve(false);
      }
    });
  }
}

class EpubProReader {
  constructor() {
    this.book = null;
    this.currentChapterIndex = 0;
    this.currentPageIndex = 0;
    this.totalPagesInChapter = 1;
    this.showControls = true;
    this.bookmarks = [];

    // Vị trí đọc neo theo ký tự; chỉ đổi khi người dùng hoặc TTS thực sự di chuyển
    this.anchor = { offset: 0, gap: null, page: 0, within: 0, textless: false };
    this.stickyTarget = null;
    this.textIndex = null;
    this.renderToken = 0;
    this.renderedBook = null;
    this.pendingImages = 0;
    this.imageUrls = new Map();
    this.brokenImageNotified = false;
    this.pageWidth = 0;
    this.expectedScrollTop = null;
    this.saveTimer = null;
    this.toastTimer = null;
    this.isSeeking = false;

    this.storage = new EpubStorage();
    this.customBooks = [];
    this.readingHistory = [];
    this.currentLibraryFilter = "all";
    this.librarySearchQuery = "";

    // Cài đặt đọc sách mặc định
    this.settings = this.loadSettings();

    // DOM Elements
    this.dom = {
      app: document.getElementById("reader-app"),
      topbar: document.getElementById("reader-topbar"),
      bottombar: document.getElementById("reader-bottombar"),
      stage: document.getElementById("reader-stage"),
      viewportPaged: document.getElementById("viewport-paged"),
      pagedContainer: document.getElementById("paged-container"),
      viewportScroll: document.getElementById("viewport-scroll"),
      scrollInner: document.getElementById("scroll-inner"),
      welcomeScreen: document.getElementById("welcome-reader-screen"),
      welcomeDropzone: document.getElementById("welcome-dropzone"),
      bookTitleDisplay: document.getElementById("book-title-display"),
      chapterSubtitleDisplay: document.getElementById("chapter-subtitle-display"),
      pageIndicator: document.getElementById("page-indicator"),
      progressSlider: document.getElementById("progress-slider"),
      progressPercent: document.getElementById("progress-percent"),
      btnPrevChapter: document.getElementById("btn-prev-chapter"),
      btnNextChapter: document.getElementById("btn-next-chapter"),
      btnPrevPage: document.getElementById("btn-prev-page"),
      btnNextPage: document.getElementById("btn-next-page"),

      // Drawers & Modals
      backdrop: document.getElementById("drawer-backdrop"),
      drawerToc: document.getElementById("drawer-toc"),
      drawerSettings: document.getElementById("drawer-settings"),
      modalUpload: document.getElementById("modal-upload"),
      modalBookmarks: document.getElementById("modal-bookmarks"),
      modalLibrary: document.getElementById("modal-library"),
      btnOpenLibrary: document.getElementById("btn-open-library"),
      btnCloseLibrary: document.getElementById("btn-close-library"),
      booksGrid: document.getElementById("books-grid"),
      librarySearchInput: document.getElementById("library-search-input"),
      btnLibraryUploadTrigger: document.getElementById("btn-library-upload-trigger"),
      btnClearHistory: document.getElementById("btn-clear-history"),
      tocList: document.getElementById("toc-list"),
      bookmarksList: document.getElementById("bookmarks-list"),
      toast: document.getElementById("toast-notice"),
      fileInput: document.getElementById("file-input"),
      dropZone: document.getElementById("drop-zone"),

      // TTS Voice Reader Floating Audio Capsule (Kéo thả tự do, siêu nhỏ gọn)
      ttsMiniBar: document.getElementById("tts-mini-bar"),
      ttsDragHandle: document.getElementById("tts-drag-handle"),
      ttsBarSkipPrev: document.getElementById("tts-bar-skip-prev"),
      ttsMiniPlayBtn: document.getElementById("tts-mini-play-btn"),
      ttsMiniPlayIcon: document.getElementById("tts-mini-play-icon"),
      ttsBarSkipNext: document.getElementById("tts-bar-skip-next"),
      ttsBarChunkBadge: document.getElementById("tts-bar-chunk-badge"),
      ttsBarVisualizer: document.getElementById("tts-bar-visualizer"),
      ttsBarVoiceLabel: document.getElementById("tts-bar-voice-label"),
      ttsMiniInfoExpand: document.getElementById("tts-mini-info-expand"),
      ttsMiniStatusText: document.getElementById("tts-mini-status-text"),
      ttsMiniText: document.getElementById("tts-mini-text"),
      ttsFloatSettingsBtn: document.getElementById("tts-float-settings-btn"),
      ttsFloatPopover: document.getElementById("tts-float-popover"),
      ttsPopoverCloseBtn: document.getElementById("tts-popover-close-btn"),
      ttsBarVoiceSelect: document.getElementById("tts-bar-voice-select"),
      ttsBarSpeedSelect: document.getElementById("tts-bar-speed-select"),
      btnBarOpenCatalog: document.getElementById("btn-bar-open-catalog"),
      barVoiceBadgeCount: document.getElementById("bar-voice-badge-count"),
      ttsMiniExpandBtn: document.getElementById("tts-mini-expand-btn"),
      ttsMiniCloseBtn: document.getElementById("tts-mini-close-btn"),

      // TTS Full Audio Player Screen (TtsAudioPlayerScreen.kt)
      ttsFullPlayer: document.getElementById("tts-full-player"),
      ttsFullMinimizeBtn: document.getElementById("tts-full-minimize-btn"),
      ttsFullBookTitle: document.getElementById("tts-full-book-title"),
      ttsFullBookAuthor: document.getElementById("tts-full-book-author"),
      ttsFullChapterTitle: document.getElementById("tts-full-chapter-title"),
      ttsFullChunkInfo: document.getElementById("tts-full-chunk-info"),
      ttsFullParagraphText: document.getElementById("tts-full-paragraph-text"),
      ttsAudioVisualizer: document.getElementById("tts-audio-visualizer"),
      ttsFullSeekSlider: document.getElementById("tts-full-seek-slider"),
      ttsFullTimeCurrent: document.getElementById("tts-full-time-current"),
      ttsFullTimeTotal: document.getElementById("tts-full-time-total"),
      ttsFullSkipPrev: document.getElementById("tts-full-skip-prev"),
      ttsFullPlayBtn: document.getElementById("tts-full-play-btn"),
      ttsFullPlayIcon: document.getElementById("tts-full-play-icon"),
      ttsFullSkipNext: document.getElementById("tts-full-skip-next"),
      ttsFullSpeedSelect: document.getElementById("tts-full-speed-select"),
      ttsFullVoiceSelect: document.getElementById("tts-full-voice-select"),
      ttsFullTimerSelect: document.getElementById("tts-full-timer-select"),

      // Voice Catalog Modal & Triggers
      btnOpenVoiceCatalog: document.getElementById("btn-open-voice-catalog"),
      modalVoiceCatalog: document.getElementById("modal-voice-catalog"),
      btnCloseVoiceCatalog: document.getElementById("btn-close-voice-catalog"),
      voiceCatalogGrid: document.getElementById("voice-catalog-grid"),
      voiceStatsInfo: document.getElementById("voice-stats-info"),
      aiVoiceBadgeCount: document.getElementById("ai-voice-badge-count")
    };

    // TTS Engine State (Đồng bộ TtsVoiceCatalog Android)
    const initialSavedVoice = localStorage.getItem("epubpro_selected_ai_voice") || "quang_minh";
    this.tts = {
      synth: window.speechSynthesis,
      utterance: null,
      isPlaying: false,
      speed: 1.0,
      selectedAiVoiceId: initialSavedVoice,
      downloadedVoiceIds: new Set([initialSavedVoice, "quang_minh", "ngoc_ngan"]),
      chunks: [],
      currentChunkIndex: 0,
      sleepTimerId: null,
      sleepTimerMode: "off",
      isFullPlayerOpen: false,
      previewingVoiceId: null,
      session: 0,          // Tăng mỗi lần đổi luồng phát để callback cũ tự vô hiệu
      started: false,
      needsRestart: false, // Đã đổi chương khi tạm dừng: lần phát sau đọc từ chương mới
      autoAdvancing: false,
      useWebSpeech: false,
      retryTimer: null,
      audioKey: ""
    };

    // Audio Engine Độc Lập cho Giọng Đọc Tiếng Việt (Không phụ thuộc Windows Speech Pack)
    this.audioPlayer = new Audio();
    // Không đặt crossOrigin = "anonymous" để trình duyệt phát trực tiếp audio stream không bị vướng CORS policy
    this.subChunks = [];
    this.currentSubChunkIndex = 0;

    window.ReaderApp = this;
    this.init();
  }

  loadSettings() {
    const saved = localStorage.getItem("epubpro_web_settings");
    const defaults = {
      themeMode: "sepia",
      fontFamily: "'Literata', serif",
      fontSizePx: 18,
      lineHeight: 1.75,
      textAlignment: "justify",
      marginPx: 32,
      readingMode: "paged"
    };
    if (saved) {
      try {
        return Object.assign({}, defaults, JSON.parse(saved));
      } catch (e) {
        return defaults;
      }
    }
    return defaults;
  }

  saveSettings() {
    localStorage.setItem("epubpro_web_settings", JSON.stringify(this.settings));
  }

  async init() {
    this.applySettings();
    this.bindEvents();
    this.loadBookmarks();
    this.initTtsVoices(); // Khởi tạo dropdown giọng AI với giá trị đã lưu ngay lập tức

    // Dọn dẹp cache sách demo cũ nếu còn sót lại
    this.cleanupDemoCache();

    // Phông chữ tải xong làm đổi độ dài dòng nên phải dàn trang lại
    if (document.fonts) {
      document.fonts.ready.then(() => this.relayout());
      document.fonts.addEventListener("loadingdone", () => this.relayout());
    }

    // Khởi tạo IndexedDB Sách & Lịch sử
    await this.storage.init();
    this.customBooks = await this.storage.getAllBooks();
    this.readingHistory = await this.storage.getHistory();

    // Khởi tạo kho giọng đọc AI Tiếng Việt tải về (TtsVoiceStorage)
    await this.initAiVoiceCatalog();

    // Khôi phục cuốn sách gần nhất từ lịch sử đọc hoặc sách đã lưu
    if (this.readingHistory.length > 0) {
      const latestHistory = this.readingHistory[0];
      const targetBook = this.customBooks.find(b => b.title === latestHistory.bookTitle);
      if (targetBook) {
        this.loadBook(targetBook, false, latestHistory.chapterIndex, positionFromRecord(latestHistory));
      } else if (this.customBooks.length > 0) {
        this.loadBook(this.customBooks[0], false);
      } else {
        this.showWelcomeScreen();
      }
    } else if (this.customBooks.length > 0) {
      this.loadBook(this.customBooks[0], false);
    } else {
      this.showWelcomeScreen();
    }

    this.renderLibrary();
  }

  /**
   * Xóa cache và lịch sử của sách demo cũ. Chỉ chạy một lần để không xóa lịch sử
   * của sách thật trùng tên.
   */
  cleanupDemoCache() {
    const flag = "epubpro_demo_cleanup_done";
    if (localStorage.getItem(flag)) return;

    const demoTitles = ["Dế Mèn Phiêu Lưu Ký", "Số Đỏ", "Tắt Đèn", "Truyện Kiều", "Sherlock Holmes: Vụ Án Thung Lũng Khủng Khiếp"];
    const savedLastBook = localStorage.getItem("epubpro_last_book");
    if (savedLastBook) {
      try {
        const parsed = JSON.parse(savedLastBook);
        if (demoTitles.includes(parsed.title)) {
          localStorage.removeItem("epubpro_last_book");
        }
      } catch (e) {}
    }

    // Dọn dẹp trong history
    let history = this.storage.getHistoryLocal();
    history = history.filter(h => !demoTitles.includes(h.bookTitle));
    localStorage.setItem("epubpro_reading_history", JSON.stringify(history));

    demoTitles.forEach(title => {
      localStorage.removeItem(`epubpro_progress_${title}`);
    });
    localStorage.setItem(flag, "1");
  }

  showWelcomeScreen() {
    this.stopTts();
    this.renderToken++;
    clearTimeout(this.saveTimer);
    this.saveTimer = null;
    this.releaseImageUrls();
    this.dom.pagedContainer.replaceChildren();
    this.dom.scrollInner.replaceChildren();
    this.tts.chunks = [];
    this.textIndex = null;
    this.renderedBook = null;
    this.book = null;
    this.dom.bookTitleDisplay.textContent = "EpubPro Web Reader";
    this.dom.chapterSubtitleDisplay.textContent = "Chưa có sách nào được mở";
    this.dom.viewportPaged.style.display = "none";
    this.dom.viewportScroll.style.display = "none";
    if (this.dom.welcomeScreen) {
      this.dom.welcomeScreen.style.display = "flex";
    }
    this.dom.pageIndicator.textContent = "0 / 0";
    this.dom.btnPrevChapter.disabled = true;
    this.dom.btnNextChapter.disabled = true;
    this.dom.progressSlider.value = 0;
    this.dom.progressPercent.textContent = "0%";
  }

  /**
   * Render lưới danh mục sách & Lịch sử đọc trong Kệ Sách (Library Modal)
   */
  async renderLibrary() {
    if (!this.dom.booksGrid) return;

    this.readingHistory = await this.storage.getHistory();
    // Xóa lưới sau khi chờ xong: từ đây chạy đồng bộ nên hai lần gọi sát nhau không vẽ trùng thẻ
    this.dom.booksGrid.innerHTML = "";
    const query = (this.librarySearchQuery || "").trim().toLowerCase();
    const filter = this.currentLibraryFilter;

    let itemsToDisplay = [];

    if (filter === "history") {
      // Hiển thị theo lịch sử đọc gần nhất
      itemsToDisplay = this.readingHistory.map(hist => {
        const bookData = this.customBooks.find(b => b.title === hist.bookTitle) || {
          id: hist.bookId,
          title: hist.bookTitle,
          author: hist.author,
          cover: hist.cover,
          coverGradient: hist.coverGradient,
          chapters: new Array(hist.totalChapters || 1)
        };
        return {
          book: bookData,
          history: hist
        };
      });
    } else {
      // Hiển thị sách từ kệ sách cá nhân
      itemsToDisplay = this.customBooks.map(b => {
        const hist = this.readingHistory.find(h => h.bookTitle === b.title);
        return {
          book: b,
          history: hist || null
        };
      });

      if (filter === "reading") {
        itemsToDisplay = itemsToDisplay.filter(item => item.history && item.history.progressPercentage > 0 && item.history.progressPercentage < 98);
      } else if (filter === "completed") {
        itemsToDisplay = itemsToDisplay.filter(item => item.history && item.history.progressPercentage >= 98);
      }
    }

    // Lọc theo tìm kiếm
    if (query.length > 0) {
      itemsToDisplay = itemsToDisplay.filter(item => {
        const t = (item.book.title || "").toLowerCase();
        const a = (item.book.author || "").toLowerCase();
        return t.includes(query) || a.includes(query);
      });
    }

    if (itemsToDisplay.length === 0) {
      this.dom.booksGrid.innerHTML = `
        <div class="library-empty-state" style="grid-column: 1 / -1;">
          <svg class="library-empty-icon" viewBox="0 0 24 24" fill="currentColor">
            <path d="M18 2H6c-1.1 0-2 .9-2 2v16c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zM6 4h5v8l-2.5-1.5L6 12V4z"/>
          </svg>
          <div style="font-size: 1.15rem; font-weight: 600; margin-bottom: 6px; color: var(--text-main);">
            ${filter === "history" ? "Chưa có lịch sử đọc nào" : "Kệ sách của bạn đang trống"}
          </div>
          <p style="font-size: 0.85rem; margin-bottom: 18px; color: var(--text-muted);">
            ${filter === "history" ? "Khi bạn mở và đọc sách, toàn bộ lịch sử và tiến độ sẽ được lưu tại đây." : "Hãy tải tệp sách .epub từ máy tính để bắt đầu trải nghiệm đọc sách."}
          </p>
          <button class="library-nav-btn" id="btn-empty-upload-trigger">
            <span>+ Chọn Tệp .epub Từ Máy</span>
          </button>
        </div>
      `;
      const btnEmptyUpload = document.getElementById("btn-empty-upload-trigger");
      if (btnEmptyUpload) {
        btnEmptyUpload.addEventListener("click", () => this.dom.fileInput.click());
      }
      return;
    }

    itemsToDisplay.forEach(item => {
      const book = item.book;
      const hist = item.history;
      const percent = hist ? Number(hist.progressPercentage) || 0 : 0;
      const isReading = hist && percent > 0;
      const isCurrentActive = this.book && this.book.title === book.title;

      const card = document.createElement("div");
      card.className = "book-card";

      const gradient = /^linear-gradient\([#\w\s,.%()-]+\)$/.test(book.coverGradient || "")
        ? book.coverGradient
        : DEFAULT_COVER_GRADIENT;

      // Định dạng thời gian đọc gần nhất
      let timeAgoText = "";
      if (hist && hist.lastReadAt) {
        const diffMs = Date.now() - hist.lastReadAt;
        const mins = Math.floor(diffMs / 60000);
        const hours = Math.floor(mins / 60);
        const days = Math.floor(hours / 24);
        if (mins < 2) timeAgoText = "Vừa xong";
        else if (mins < 60) timeAgoText = `${mins} phút trước`;
        else if (hours < 24) timeAgoText = `${hours} giờ trước`;
        else timeAgoText = new Date(hist.lastReadAt).toLocaleDateString("vi-VN");
      }

      card.innerHTML = `
        <div class="book-card-cover">
          <div class="book-card-badge">${percent >= 98 ? "Đã xong" : (isReading ? "Đang đọc" : "Chưa đọc")}</div>
          <div class="book-card-cover-text">
            <div class="book-card-cover-title">${escapeHtml(book.title)}</div>
            <div class="book-card-cover-author">${escapeHtml(book.author || "Khuyết danh")}</div>
          </div>
        </div>
        <div class="book-card-body">
          <div style="margin-bottom: 6px;">
            ${timeAgoText ? `<span class="history-last-read-tag">⏳ ${timeAgoText}</span>` : ""}
            ${hist && hist.chapterTitle ? `<div style="font-size: 0.8rem; font-weight: 600; color: var(--text-main); margin-top: 4px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;">${escapeHtml(hist.chapterTitle)}</div>` : ""}
          </div>
          <div class="book-card-meta">
            <span>${book.chapters ? book.chapters.length : 1} chương</span>
            <span>${isReading ? `Đã đọc ${percent}%` : "Chưa đọc"}</span>
          </div>
          <div class="book-card-progress-bar">
            <div class="book-card-progress-fill" style="width: ${percent}%;"></div>
          </div>
          <div class="book-card-footer">
            <button class="read-btn ${isCurrentActive ? "active" : ""}">
              ${isCurrentActive ? "Đang đọc dở" : (isReading ? "Đọc tiếp ›" : "Bắt đầu đọc ›")}
            </button>
            <button class="delete-book-btn" title="Xóa khỏi kệ sách" aria-label="Xóa khỏi kệ sách">✕</button>
          </div>
        </div>
      `;

      card.querySelector(".book-card-cover").style.background = gradient;

      const readBtn = card.querySelector(".read-btn");
      const handleOpenBook = async () => {
        let fullBook = book;
        // Mục lịch sử không còn sách chỉ có mảng chương rỗng ruột
        if (!fullBook.chapters || !fullBook.chapters[0]) {
          fullBook = await this.storage.getBook(book.id);
        }
        if (fullBook) {
          const targetChap = hist ? hist.chapterIndex : 0;
          this.loadBook(fullBook, true, targetChap, hist ? positionFromRecord(hist) : {});
          this.closeAllDrawers();
        } else {
          this.showToast("Không tìm thấy dữ liệu sách");
        }
      };

      card.addEventListener("click", handleOpenBook);
      if (readBtn) {
        readBtn.addEventListener("click", (e) => {
          e.stopPropagation();
          handleOpenBook();
        });
      }

      const deleteBtn = card.querySelector(".delete-book-btn");
      if (deleteBtn) {
        deleteBtn.addEventListener("click", async (e) => {
          e.stopPropagation();
          if (confirm(`Bạn có chắc muốn xóa cuốn sách "${book.title}" khỏi kệ sách và lịch sử đọc không?`)) {
            // Còn bản khác cùng tên thì giữ lịch sử vì lịch sử lưu theo tên sách
            const hasOtherCopy = this.customBooks.some(b => b.id !== book.id && b.title === book.title);
            const isOpen = this.book && (this.book.id === book.id || (!hasOtherCopy && this.book.title === book.title));
            if (isOpen) {
              this.showWelcomeScreen();
            }
            await this.storage.deleteBook(book.id, hasOtherCopy ? null : book.title);
            this.customBooks = this.customBooks.filter(b => b.id !== book.id);
            if (!hasOtherCopy) {
              this.readingHistory = this.readingHistory.filter(h => h.bookTitle !== book.title);
            }
            this.renderLibrary();
            this.showToast(`Đã xóa "${book.title}"`);
          }
        });
      }

      this.dom.booksGrid.appendChild(card);
    });
  }

  /**
   * Tải một cuốn sách vào Reader
   *
   * @param {Object} bookData Dữ liệu sách.
   * @param {boolean} [rememberAsLast] Có ghi nhớ là cuốn mở gần nhất hay không. Không ghi lại nội dung
   *        sách: sách đã được lưu lúc nhập, ghi lại từ bộ nhớ có thể đè bản mới hơn của tab khác.
   * @param {number|null} [targetChapter] Chương cần mở; null thì lấy theo lịch sử đọc.
   * @param {Object|null} [target] Vị trí trong chương (xem renderChapter).
   */
  loadBook(bookData, rememberAsLast = true, targetChapter = null, target = null) {
    if (!bookData || !bookData.chapters || !bookData.chapters[0]) {
      this.showToast("Dữ liệu sách không hợp lệ");
      return;
    }

    // Ghi nốt vị trí của cuốn đang mở trước khi đổi sách
    this.flushSave();
    this.stopTts();

    this.book = bookData;
    this.renderedBook = null;
    this.brokenImageNotified = false;
    if (this.dom.welcomeScreen) {
      this.dom.welcomeScreen.style.display = "none";
    }
    this.dom.bookTitleDisplay.textContent = this.book.title;

    // Tìm lịch sử đọc dở gần nhất nếu không truyền param cụ thể
    if (targetChapter === null) {
      const hist = this.readingHistory.find(h => h.bookTitle === this.book.title);
      targetChapter = hist ? hist.chapterIndex || 0 : 0;
      target = hist ? positionFromRecord(hist) : {};
    }

    if (!this.book.chapters[targetChapter]) {
      targetChapter = 0;
      target = {};
    }

    this.currentChapterIndex = targetChapter;
    this.showToast(`Đã mở: ${this.book.title}`);

    // Render TOC & Chapter
    this.renderToc();
    this.renderChapter(targetChapter, target || {});

    if (rememberAsLast) {
      localStorage.setItem("epubpro_last_book_id", this.book.id);
    }
  }

  /**
   * Dựng danh sách mục lục của cuốn sách đang mở.
   */
  renderToc() {
    this.dom.tocList.innerHTML = "";
    if (!this.book || !this.book.chapters) return;

    this.book.chapters.forEach((chap, idx) => {
      const li = document.createElement("li");
      const btn = document.createElement("button");
      btn.className = `toc-item-btn ${idx === this.currentChapterIndex ? "active" : ""}`;
      const title = document.createElement("span");
      title.textContent = chap.title;
      const number = document.createElement("span");
      number.className = "toc-item-number";
      number.textContent = `Ch.${idx + 1}`;
      btn.append(title, number);
      btn.addEventListener("click", () => {
        this.goToChapter(idx);
        this.closeAllDrawers();
      });
      li.appendChild(btn);
      this.dom.tocList.appendChild(li);
    });
  }

  /**
   * Hiển thị một chương và đặt vị trí đọc.
   *
   * @param {number} chapterIdx Chỉ số chương.
   * @param {Object} [target] Vị trí đích: {offset, gap, mode} ký tự, {page} trang (bản ghi cũ),
   *        {within} tỷ lệ 0..1, {fragment} neo liên kết, {atEnd} cuối chương; rỗng là đầu chương.
   */
  renderChapter(chapterIdx, target = {}) {
    if (!this.book || !this.book.chapters[chapterIdx]) return;

    this.flushSave();
    const chapterChanged = this.renderedBook !== this.book || this.currentChapterIndex !== chapterIdx;
    const token = ++this.renderToken;
    this.releaseImageUrls();

    this.renderedBook = this.book;
    this.currentChapterIndex = chapterIdx;
    this.currentPageIndex = 0;
    this.totalPagesInChapter = 1;
    this.textIndex = null;
    const isSticky = target.atEnd || target.fragment || target.page !== undefined || target.within !== undefined;
    this.stickyTarget = isSticky ? target : null;
    const gap = target.mode === this.settings.readingMode ? target.gap : null;
    this.anchor = { offset: target.offset || 0, gap: gap ?? null, page: 0, within: 0, textless: false };

    const chapter = this.book.chapters[chapterIdx];
    this.dom.chapterSubtitleDisplay.textContent = chapter.title;

    const fragment = this.buildChapterContent(chapter, token);

    // Cập nhật nội dung vào DOM
    const paged = this.settings.readingMode === "paged";
    this.dom.viewportPaged.style.display = paged ? "flex" : "none";
    this.dom.viewportScroll.style.display = paged ? "none" : "block";
    this.dom.pagedContainer.replaceChildren();
    this.dom.scrollInner.replaceChildren();
    this.getContentContainer().appendChild(fragment);
    if (!paged) this.setScrollTop(0);

    // Chuẩn bị lại danh sách đoạn văn TTS cho chapter mới
    this.prepareTtsChunks();

    this.layoutContent();
    this.restorePosition();

    // Cập nhật trạng thái nút Next/Prev Chapter
    this.dom.btnPrevChapter.disabled = this.currentChapterIndex <= 0;
    this.dom.btnNextChapter.disabled = this.currentChapterIndex >= this.book.chapters.length - 1;

    // Highlight active chapter trong TOC
    const tocButtons = this.dom.tocList.querySelectorAll(".toc-item-btn");
    tocButtons.forEach((btn, idx) => {
      btn.classList.toggle("active", idx === this.currentChapterIndex);
    });

    // Còn ảnh đang tải thì số trang chưa đúng: để bước tải xong ghi, tránh đè vị trí đang nhớ
    if (this.pendingImages <= 0) this.saveProgress();
    this.syncTtsAfterRender(chapterChanged);
  }

  /**
   * Dựng nội dung chương an toàn từ chuỗi đã lưu và gắn ảnh cho riêng chương này.
   *
   * @param {Object} chapter Chương cần dựng.
   * @param {number} token Mã lần render, để bỏ qua sự kiện tải ảnh của chương cũ.
   * @returns {DocumentFragment} Nội dung sẵn sàng gắn vào trang.
   */
  buildChapterContent(chapter, token) {
    const fragment = document.importNode(window.sanitizeEpubFragment(chapter.content, chapter.path), true);

    // Trang chỉ có một h1 (tên sách) nên h1 trong sách được hạ xuống h2
    fragment.querySelectorAll("h1").forEach(h1 => {
      const h2 = document.createElement("h2");
      for (const attr of h1.attributes) h2.setAttribute(attr.name, attr.value);
      h2.setAttribute("data-epub-h1", "");
      h2.append(...h1.childNodes);
      h1.replaceWith(h2);
    });

    fragment.querySelectorAll("a[data-epub-href]").forEach(a => a.setAttribute("href", "#"));
    this.hydrateImages(fragment, token);
    return fragment;
  }

  /**
   * Tạo blob URL cho ảnh của chương đang mở; thay ảnh của sách lưu từ bản cũ bằng chữ thay thế.
   *
   * @param {DocumentFragment} fragment Nội dung chương.
   * @param {number} token Mã lần render.
   */
  hydrateImages(fragment, token) {
    const resources = this.book.resources;
    this.pendingImages = 0;

    fragment.querySelectorAll("img, image").forEach(img => {
      const isSvg = img.localName === "image";
      const path = img.getAttribute("data-epub-src");

      if (img.hasAttribute("data-epub-broken") && !resources) {
        const note = document.createElement("span");
        note.className = "epub-image-missing";
        note.setAttribute("role", "img");
        const label = img.getAttribute("alt") ? `Ảnh: ${img.getAttribute("alt")}` : "Ảnh chưa khôi phục được";
        note.setAttribute("aria-label", label);
        note.dataset.label = label;
        (isSvg ? img.closest("svg") || img : img).replaceWith(note);
        this.imagesMissing = true;
        return;
      }

      if (path && resources && Object.prototype.hasOwnProperty.call(resources, path)) {
        let url = this.imageUrls.get(path);
        if (!url) {
          url = URL.createObjectURL(resources[path]);
          this.imageUrls.set(path, url);
        }
        img.setAttribute(isSvg ? "href" : "src", url);
      }

      if (img.getAttribute(isSvg ? "href" : "src")) {
        this.pendingImages++;
        const settled = () => {
          if (token !== this.renderToken) return;
          this.pendingImages--;
          this.relayout();
          if (this.pendingImages <= 0) this.saveProgress();
        };
        img.addEventListener("load", settled, { once: true });
        img.addEventListener("error", settled, { once: true });
      }
    });

    if (this.imagesMissing && !this.brokenImageNotified) {
      this.brokenImageNotified = true;
      this.showToast("Hãy nhập lại tệp EPUB để khôi phục ảnh");
    }
    this.imagesMissing = false;
  }

  /**
   * Thu hồi blob URL ảnh của chương trước.
   */
  releaseImageUrls() {
    this.imageUrls.forEach(url => URL.revokeObjectURL(url));
    this.imageUrls.clear();
  }

  /**
   * @returns {HTMLElement} Vùng chứa nội dung của chế độ đọc hiện tại.
   */
  getContentContainer() {
    return this.settings.readingMode === "paged" ? this.dom.pagedContainer : this.dom.scrollInner;
  }

  /**
   * Tính bề rộng cột và số trang trong chế độ phân trang ngang. Cột chữ tối đa (784 - 2 * lề) px,
   * canh giữa; bước lật trang luôn bằng bề rộng khung nhìn.
   */
  layoutContent() {
    if (this.settings.readingMode !== "paged") return;

    const container = this.dom.pagedContainer;
    const viewportWidth = this.dom.viewportPaged.clientWidth || window.innerWidth;
    const margin = this.settings.marginPx;
    const textWidth = Math.min(viewportWidth - 2 * margin, 784 - 2 * margin);
    const side = (viewportWidth - textWidth) / 2;

    this.pageWidth = viewportWidth;
    container.style.width = `${viewportWidth}px`;
    container.style.columnWidth = `${textWidth}px`;
    container.style.columnGap = `${2 * side}px`;
    container.style.paddingLeft = `${side}px`;
    container.style.paddingRight = `${side}px`;

    this.totalPagesInChapter = Math.max(1, Math.ceil((container.scrollWidth - side) / viewportWidth - 0.001));
  }

  /**
   * Dàn trang lại (đổi cỡ chữ, lề, phông, kích thước cửa sổ, ảnh tải xong) và giữ nguyên chỗ đang đọc.
   */
  relayout() {
    if (!this.book || !this.renderedBook) return;
    this.layoutContent();
    this.restorePosition();
  }

  /**
   * Đặt khung nhìn theo đích đang chờ (nếu người dùng chưa di chuyển) hoặc theo neo đọc.
   */
  restorePosition() {
    const paged = this.settings.readingMode === "paged";
    const vp = this.dom.viewportScroll;
    const target = this.stickyTarget;

    if (!target) {
      if (this.anchor.textless) {
        if (paged) this.applyPage(this.anchor.page);
        else this.setScrollTop(this.anchor.within * (vp.scrollHeight - vp.clientHeight));
      } else {
        this.scrollToAnchor(this.anchor.offset, this.anchor.gap);
      }
    } else {
      if (target.atEnd) {
        if (paged) this.applyPage(this.totalPagesInChapter - 1);
        else this.setScrollTop(vp.scrollHeight);
      } else if (target.fragment) {
        this.showElement(this.findFragment(target.fragment));
      } else if (target.within !== undefined) {
        if (paged) this.applyPage(Math.round(target.within * (this.totalPagesInChapter - 1)));
        else this.setScrollTop(target.within * (vp.scrollHeight - vp.clientHeight));
      } else {
        if (paged) this.applyPage(target.page);
        else this.setScrollTop(0);
      }
      this.captureAnchor(true);
      // Đích "cuối chương" giữ tới khi người dùng di chuyển; các đích khác bỏ khi ảnh đã tải hết
      if (!target.atEnd && this.pendingImages <= 0) this.stickyTarget = null;
    }
    this.updateReadingUi();
  }

  /**
   * Gom các text node của chương thành chỉ mục theo offset ký tự.
   *
   * @returns {{nodes: Text[], starts: number[], total: number}} Chỉ mục văn bản.
   */
  getTextIndex() {
    if (this.textIndex) return this.textIndex;
    const nodes = [];
    const starts = [];
    let total = 0;
    // Chữ trong hình SVG không theo thứ tự dòng nên không dùng làm neo
    const walker = document.createTreeWalker(this.getContentContainer(), NodeFilter.SHOW_TEXT, node => (
      node.parentElement.closest("svg") ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT
    ));
    while (walker.nextNode()) {
      const node = walker.currentNode;
      if (!node.length) continue;
      nodes.push(node);
      starts.push(total);
      total += node.length;
    }
    this.textIndex = { nodes, starts, total };
    return this.textIndex;
  }

  /**
   * Khung chữ nhật của một ký tự theo offset trong chương.
   *
   * @param {number} offset Offset ký tự.
   * @returns {DOMRect|null} null nếu ký tự không được vẽ (khoảng trắng bị gộp, nội dung ẩn).
   */
  getCharRect(offset) {
    const { nodes, starts } = this.getTextIndex();
    let lo = 0;
    let hi = nodes.length - 1;
    while (lo < hi) {
      const mid = (lo + hi + 1) >> 1;
      if (starts[mid] <= offset) lo = mid;
      else hi = mid - 1;
    }
    const range = document.createRange();
    range.setStart(nodes[lo], offset - starts[lo]);
    range.setEnd(nodes[lo], offset - starts[lo] + 1);
    const rect = range.getClientRects()[0];
    return rect && (rect.width || rect.height) ? rect : null;
  }

  /**
   * Trang chứa một khung chữ nhật, đúng cả khi đang chạy hiệu ứng lật trang.
   *
   * @param {DOMRect} rect Khung cần xét.
   * @returns {number} Chỉ số trang.
   */
  pageOf(rect) {
    const left = this.dom.pagedContainer.getBoundingClientRect().left;
    return Math.floor((rect.left - left) / (this.pageWidth || window.innerWidth || 1));
  }

  /**
   * @returns {number} Tọa độ dọc của dòng đọc đầu tiên trong chế độ cuộn (ngay dưới thanh trên).
   */
  getReadingLine() {
    return this.dom.viewportScroll.getBoundingClientRect().top + this.dom.topbar.offsetHeight;
  }

  /**
   * Tìm ký tự đầu tiên đang thấy bằng tìm kiếm nhị phân trên khung của từng ký tự.
   *
   * @returns {{offset: number, gap: number}|null} Offset và độ lệch (số trang ở chế độ lật trang,
   *          số px ở chế độ cuộn) so với mép đọc; null nếu chương không có chữ.
   */
  getReadingAnchor() {
    const { total } = this.getTextIndex();
    if (!total) return null;
    const paged = this.settings.readingMode === "paged";
    const line = paged ? 0 : this.getReadingLine();
    const isVisible = paged
      ? rect => this.pageOf(rect) >= this.currentPageIndex
      : rect => rect.bottom > line + 1;

    let lo = 0;
    let hi = total;
    let found = null;
    while (lo < hi) {
      const mid = (lo + hi) >> 1;
      let probe = mid;
      let rect = null;
      while (probe < hi && !(rect = this.getCharRect(probe))) probe++;
      if (!rect) {
        hi = mid;
      } else if (isVisible(rect)) {
        found = { offset: probe, rect };
        hi = mid;
      } else {
        lo = probe + 1;
      }
    }

    if (!found) {
      for (let i = total - 1; i >= 0 && !found; i--) {
        const rect = this.getCharRect(i);
        if (rect) found = { offset: i, rect };
      }
    }
    if (!found) return null;

    const gap = paged ? this.pageOf(found.rect) - this.currentPageIndex : found.rect.top - line;
    return { offset: found.offset, gap };
  }

  /**
   * Đưa khung nhìn về ký tự đã neo.
   *
   * @param {number} offset Offset ký tự trong chương.
   * @param {number|null} [gap] Độ lệch đã ghi khi neo; null thì dùng mặc định.
   */
  scrollToAnchor(offset, gap = null) {
    const paged = this.settings.readingMode === "paged";
    const { total } = this.getTextIndex();
    let rect = null;
    if (total && (offset > 0 || gap)) {
      for (let i = Math.min(offset, total - 1); i < total && !rect; i++) {
        rect = this.getCharRect(i);
      }
    }

    if (!rect) {
      if (paged) this.applyPage(0);
      else this.setScrollTop(0);
    } else if (paged) {
      this.applyPage(this.pageOf(rect) - (gap || 0));
    } else {
      const lineGap = gap ?? 4;
      this.setScrollTop(this.dom.viewportScroll.scrollTop + rect.top - this.getReadingLine() - lineGap);
    }
  }

  /**
   * Ghi neo đọc theo vị trí đang hiển thị.
   *
   * @param {boolean} [keepTarget] true khi neo được ghi trong lúc khôi phục đích đang chờ.
   */
  captureAnchor(keepTarget = false) {
    const found = this.getReadingAnchor();
    this.anchor = {
      offset: found ? found.offset : 0,
      gap: found ? found.gap : null,
      page: this.currentPageIndex,
      within: this.getWithinChapter(),
      textless: !found
    };
    if (!keepTarget) this.stickyTarget = null;
  }

  /**
   * Đặt vị trí cuộn tức thời và ghi nhớ để sự kiện scroll tương ứng không bị coi là người dùng cuộn.
   *
   * @param {number} top Vị trí cuộn mong muốn.
   */
  setScrollTop(top) {
    const vp = this.dom.viewportScroll;
    vp.scrollTo({ top: Math.max(0, top), behavior: "instant" });
    this.expectedScrollTop = vp.scrollTop;
  }

  /**
   * Người dùng hoặc TTS cuộn: cập nhật neo, tiến độ và hẹn lưu.
   */
  handleScroll() {
    if (!this.book || this.settings.readingMode !== "scroll") return;
    const top = this.dom.viewportScroll.scrollTop;
    if (this.expectedScrollTop !== null && Math.abs(top - this.expectedScrollTop) < 2) return;
    this.expectedScrollTop = null;
    this.captureAnchor();
    this.updateReadingUi();
    clearTimeout(this.saveTimer);
    this.saveTimer = setTimeout(() => {
      this.saveTimer = null;
      this.saveProgress();
    }, 300);
  }

  /**
   * Ghi ngay tiến độ đang chờ (đóng trang, ẩn tab, đổi chương).
   */
  flushSave() {
    if (!this.saveTimer) return;
    clearTimeout(this.saveTimer);
    this.saveTimer = null;
    this.saveProgress();
  }

  /**
   * Chuyển khung nhìn tới một trang mà không đổi neo (dùng khi dàn trang lại).
   *
   * @param {number} pageIdx Trang đích, tự giới hạn trong chương.
   * @param {boolean} [smooth] Có hiệu ứng lật hay không.
   */
  applyPage(pageIdx, smooth = false) {
    const container = this.dom.pagedContainer;
    this.currentPageIndex = Math.min(this.totalPagesInChapter - 1, Math.max(0, pageIdx || 0));
    if (!smooth) container.style.transition = "none";
    container.style.transform = `translateX(${-this.currentPageIndex * (this.pageWidth || window.innerWidth)}px)`;
    if (!smooth) {
      void container.offsetWidth;
      container.style.transition = "";
    }
  }

  /**
   * Lật trang theo thao tác của người dùng hoặc TTS; vượt biên thì sang chương kề.
   *
   * @param {number} pageIdx Trang đích.
   * @param {boolean} [smooth] Có hiệu ứng lật hay không.
   */
  goToPage(pageIdx, smooth = true) {
    if (!this.book || this.settings.readingMode !== "paged") return;

    if (pageIdx < 0) {
      if (this.currentChapterIndex > 0) {
        this.goToChapter(this.currentChapterIndex - 1, { atEnd: true });
      }
      return;
    }

    if (pageIdx >= this.totalPagesInChapter) {
      if (this.currentChapterIndex < this.book.chapters.length - 1) {
        this.goToChapter(this.currentChapterIndex + 1);
      }
      return;
    }

    this.applyPage(pageIdx, smooth);
    this.captureAnchor();
    this.updateReadingUi();
    this.saveProgress();
  }

  /**
   * @returns {string} Kiểu cuộn tôn trọng thiết lập giảm chuyển động của hệ điều hành.
   */
  scrollBehavior() {
    return window.matchMedia("(prefers-reduced-motion: reduce)").matches ? "auto" : "smooth";
  }

  /**
   * Tiến một trang; chế độ cuộn thì cuộn xuống, đã ở đáy thì sang chương kế.
   */
  nextPage() {
    if (!this.book) return;
    if (this.settings.readingMode === "paged") {
      this.goToPage(this.currentPageIndex + 1);
      return;
    }
    const vp = this.dom.viewportScroll;
    if (vp.scrollTop >= vp.scrollHeight - vp.clientHeight - 2) {
      this.nextChapter();
    } else {
      vp.scrollBy({ top: vp.clientHeight * 0.75, behavior: this.scrollBehavior() });
    }
  }

  /**
   * Lùi một trang; chế độ cuộn thì cuộn lên, đã ở đỉnh thì về cuối chương trước.
   */
  prevPage() {
    if (!this.book) return;
    if (this.settings.readingMode === "paged") {
      this.goToPage(this.currentPageIndex - 1);
      return;
    }
    const vp = this.dom.viewportScroll;
    if (vp.scrollTop <= 2) {
      if (this.currentChapterIndex > 0) {
        this.goToChapter(this.currentChapterIndex - 1, { atEnd: true });
      }
    } else {
      vp.scrollBy({ top: -vp.clientHeight * 0.75, behavior: this.scrollBehavior() });
    }
  }

  /**
   * Mở một chương.
   *
   * @param {number} chapIdx Chỉ số chương.
   * @param {Object} [target] Vị trí trong chương (xem renderChapter).
   */
  goToChapter(chapIdx, target = {}) {
    if (!this.book || chapIdx < 0 || chapIdx >= this.book.chapters.length) return;
    this.renderChapter(chapIdx, target);
  }

  /**
   * Mở chương kế tiếp nếu có.
   */
  nextChapter() {
    if (!this.book) return;
    if (this.currentChapterIndex < this.book.chapters.length - 1) {
      this.goToChapter(this.currentChapterIndex + 1);
    }
  }

  /**
   * Mở chương liền trước nếu có.
   */
  prevChapter() {
    if (!this.book) return;
    if (this.currentChapterIndex > 0) {
      this.goToChapter(this.currentChapterIndex - 1);
    }
  }

  /**
   * @param {string} fragment Tên neo trong liên kết.
   * @returns {Element|null} Phần tử có data-epub-id tương ứng.
   */
  findFragment(fragment) {
    const container = this.getContentContainer();
    for (const name of [fragment, safeDecodeEpubPath(fragment)]) {
      const found = container.querySelector(`[data-epub-id="${CSS.escape(name)}"]`);
      if (found) return found;
    }
    return null;
  }

  /**
   * Đưa một phần tử vào khung nhìn.
   *
   * @param {Element|null} el Phần tử đích; null thì về đầu chương.
   */
  showElement(el) {
    const rect = el ? el.getClientRects()[0] : null;
    if (this.settings.readingMode === "paged") {
      this.applyPage(rect ? this.pageOf(rect) : 0);
    } else {
      this.setScrollTop(rect ? this.dom.viewportScroll.scrollTop + rect.top - this.getReadingLine() - 4 : 0);
    }
  }

  /**
   * Nhảy theo liên kết nội bộ của sách.
   *
   * @param {string} href Giá trị data-epub-href dạng "đường-dẫn#neo".
   */
  followLink(href) {
    const hashAt = href.indexOf("#");
    const path = hashAt >= 0 ? href.slice(0, hashAt) : href;
    const fragment = hashAt >= 0 ? href.slice(hashAt + 1) : "";
    const decoded = safeDecodeEpubPath(path);
    const index = this.book.chapters.findIndex(c => c.path === path || c.path === decoded);

    if (index < 0) {
      this.showToast("Không tìm thấy mục được liên kết");
    } else if (index === this.currentChapterIndex && fragment) {
      this.showElement(this.findFragment(fragment));
      this.captureAnchor();
      this.updateReadingUi();
      this.saveProgress();
    } else {
      this.goToChapter(index, fragment ? { fragment } : {});
    }
  }

  /**
   * @returns {number} Tiến độ trong chương hiện tại, từ 0 đến 1.
   */
  getWithinChapter() {
    const isLast = this.currentChapterIndex === this.book.chapters.length - 1;
    if (this.settings.readingMode === "paged") {
      return this.totalPagesInChapter > 1
        ? this.currentPageIndex / (this.totalPagesInChapter - 1)
        : (isLast ? 1 : 0);
    }
    const vp = this.dom.viewportScroll;
    const max = vp.scrollHeight - vp.clientHeight;
    return max > 1 ? Math.min(1, vp.scrollTop / max) : (isLast ? 1 : 0);
  }

  /**
   * @returns {number} Phần trăm tiến độ cả sách, dùng chung cho thanh trượt và lịch sử.
   */
  getBookPercent() {
    return computeProgressPercent(this.currentChapterIndex, this.book.chapters.length, this.getWithinChapter());
  }

  /**
   * Cập nhật chỉ báo trang (hoặc % chương khi cuộn) và thanh trượt.
   */
  updateReadingUi() {
    if (!this.book) return;
    this.dom.pageIndicator.textContent = this.settings.readingMode === "paged"
      ? `Trang ${this.currentPageIndex + 1} / ${this.totalPagesInChapter}`
      : `${Math.round(this.getWithinChapter() * 100)}% chương`;
    this.updateProgressSlider();
  }

  /**
   * Đặt thanh trượt và nhãn phần trăm theo vị trí hiện tại (bỏ qua khi đang kéo).
   */
  updateProgressSlider() {
    if (!this.book || !this.book.chapters || this.book.chapters.length === 0 || this.isSeeking) return;
    const percent = this.getBookPercent();
    this.dom.progressSlider.value = percent.toFixed(1);
    this.dom.progressPercent.textContent = `${Math.round(percent)}%`;
  }

  /**
   * Các trường mô tả vị trí đọc, dùng chung cho lịch sử và dấu trang (đọc lại bằng positionFromRecord).
   *
   * @returns {{charOffset: number, anchorGap: number|null, anchorMode: string, textless: boolean, within: number}}
   *          Vị trí đọc hiện tại.
   */
  getAnchorFields() {
    return {
      charOffset: this.anchor.offset,
      anchorGap: this.anchor.gap,
      anchorMode: this.settings.readingMode,
      textless: this.anchor.textless,
      within: this.getWithinChapter()
    };
  }

  /**
   * Lưu lại tiến độ và Lịch sử đọc (Chuẩn ReadingHistoryRecord Android)
   */
  saveProgress() {
    if (!this.book || !this.book.chapters || this.renderedBook !== this.book) return;

    const totalChapters = this.book.chapters.length || 1;
    const percent = Math.round(this.getBookPercent());
    const curChap = this.book.chapters[this.currentChapterIndex];
    const cover = this.book.cover;

    const historyRecord = {
      bookId: this.book.id || ("book-" + this.book.title),
      bookTitle: this.book.title,
      author: this.book.author || "Khuyết danh",
      cover: typeof cover === "string" && !cover.startsWith("blob:") ? cover : null,
      coverGradient: this.book.coverGradient || DEFAULT_COVER_GRADIENT,
      chapterIndex: this.currentChapterIndex,
      chapterTitle: curChap ? curChap.title : `Chương ${this.currentChapterIndex + 1}`,
      pageIndex: this.currentPageIndex,
      ...this.getAnchorFields(),
      totalPagesInChapter: this.totalPagesInChapter,
      progressPercentage: percent,
      totalChapters: totalChapters,
      lastReadAt: Date.now(),
      updatedAt: Date.now()
    };

    this.readingHistory = [historyRecord, ...this.readingHistory.filter(h => h.bookTitle !== historyRecord.bookTitle)];
    this.storage.saveHistory(historyRecord);
  }

  toggleControls() {
    this.showControls = !this.showControls;
    this.dom.topbar.classList.toggle("hidden", !this.showControls);
    this.dom.bottombar.classList.toggle("hidden", !this.showControls);
  }

  /**
   * Áp dụng Theme, Font, Cỡ chữ, Giãn dòng, Căn lề vào DOM
   */
  applySettings() {
    document.documentElement.setAttribute("data-theme", this.settings.themeMode);

    const root = document.documentElement;
    root.style.setProperty("--book-font", this.settings.fontFamily);
    root.style.setProperty("--book-font-size", `${this.settings.fontSizePx}px`);
    root.style.setProperty("--book-line-height", `${this.settings.lineHeight}`);
    root.style.setProperty("--book-text-align", this.settings.textAlignment);
    root.style.setProperty("--book-margin", `${this.settings.marginPx}px`);

    const styleEl = document.getElementById("dynamic-reader-styles") || document.createElement("style");
    styleEl.id = "dynamic-reader-styles";
    styleEl.textContent = `
      .chapter-content, .paged-column-container, .scroll-inner-wrapper {
        font-family: ${this.settings.fontFamily} !important;
        font-size: ${this.settings.fontSizePx}px !important;
        line-height: ${this.settings.lineHeight} !important;
        text-align: ${this.settings.textAlignment} !important;
      }
    `;
    if (!document.getElementById("dynamic-reader-styles")) {
      document.head.appendChild(styleEl);
    }

    this.updateSettingsUI();
    this.relayout();
  }

  updateSettingsUI() {
    document.querySelectorAll(".theme-pill-btn").forEach(btn => {
      btn.classList.toggle("active", btn.getAttribute("data-theme-val") === this.settings.themeMode);
    });

    document.querySelectorAll(".chip-font-btn").forEach(btn => {
      btn.classList.toggle("active", btn.getAttribute("data-font-val") === this.settings.fontFamily);
    });

    const fsDisplay = document.getElementById("val-font-size");
    const fsSlider = document.getElementById("slider-font-size");
    if (fsDisplay) fsDisplay.textContent = `${this.settings.fontSizePx}px`;
    if (fsSlider) fsSlider.value = this.settings.fontSizePx;

    const lhDisplay = document.getElementById("val-line-height");
    const lhSlider = document.getElementById("slider-line-height");
    if (lhDisplay) lhDisplay.textContent = `${this.settings.lineHeight}`;
    if (lhSlider) lhSlider.value = this.settings.lineHeight;

    const mgDisplay = document.getElementById("val-margin");
    const mgSlider = document.getElementById("slider-margin");
    if (mgDisplay) mgDisplay.textContent = `${this.settings.marginPx}px`;
    if (mgSlider) mgSlider.value = this.settings.marginPx;

    document.querySelectorAll(".chip-align-btn").forEach(btn => {
      btn.classList.toggle("active", btn.getAttribute("data-align-val") === this.settings.textAlignment);
    });

    document.querySelectorAll(".seg-mode-btn").forEach(btn => {
      btn.classList.toggle("active", btn.getAttribute("data-mode-val") === this.settings.readingMode);
    });
  }

  /**
   * Bookmark Management
   */
  loadBookmarks() {
    const saved = localStorage.getItem("epubpro_bookmarks");
    if (saved) {
      try {
        this.bookmarks = JSON.parse(saved);
      } catch (e) {
        this.bookmarks = [];
      }
    }
    this.renderBookmarks();
  }

  saveBookmarks() {
    localStorage.setItem("epubpro_bookmarks", JSON.stringify(this.bookmarks));
    this.renderBookmarks();
  }

  addBookmark() {
    if (!this.book) return;
    const chap = this.book.chapters[this.currentChapterIndex];
    const newBm = {
      id: Date.now(),
      bookTitle: this.book.title,
      chapterIndex: this.currentChapterIndex,
      chapterTitle: chap ? chap.title : `Chương ${this.currentChapterIndex + 1}`,
      pageIndex: this.currentPageIndex,
      ...this.getAnchorFields(),
      dateString: new Date().toLocaleDateString("vi-VN", { hour: "2-digit", minute: "2-digit" })
    };
    this.bookmarks.unshift(newBm);
    this.saveBookmarks();
    this.showToast("Đã lưu dấu trang vị trí hiện tại");
  }

  renderBookmarks() {
    this.dom.bookmarksList.innerHTML = "";
    if (this.bookmarks.length === 0) {
      this.dom.bookmarksList.innerHTML = `
        <div style="text-align: center; padding: 32px 16px; color: var(--text-muted);">
          <p>Chưa có dấu trang nào được lưu.</p>
        </div>
      `;
      return;
    }

    this.bookmarks.forEach(bm => {
      const div = document.createElement("div");
      div.className = "toc-item-btn";
      div.style.marginBottom = "8px";
      div.innerHTML = `
        <div style="flex: 1;">
          <div style="font-weight: 600; color: var(--text-main); font-size: 0.9rem;">${escapeHtml(bm.chapterTitle)}</div>
          <div style="font-size: 0.75rem; color: var(--text-muted);">${escapeHtml(bm.bookTitle)} • Trang ${Number(bm.pageIndex) + 1} • ${escapeHtml(bm.dateString)}</div>
        </div>
        <button class="icon-btn delete-bm-btn" title="Xóa dấu trang" aria-label="Xóa dấu trang">✕</button>
      `;
      div.querySelector(".delete-bm-btn").addEventListener("click", (e) => {
        e.stopPropagation();
        this.bookmarks = this.bookmarks.filter(b => b.id !== bm.id);
        this.saveBookmarks();
      });
      div.addEventListener("click", async () => {
        if (this.book && this.book.title === bm.bookTitle) {
          this.goToChapter(bm.chapterIndex, positionFromRecord(bm));
        } else {
          const targetBook = this.customBooks.find(b => b.title === bm.bookTitle);
          if (targetBook) {
            this.loadBook(targetBook, true, bm.chapterIndex, positionFromRecord(bm));
          } else {
            this.showToast("Dấu trang thuộc cuốn sách chưa được tải vào kệ");
          }
        }
        this.closeAllDrawers();
      });
      this.dom.bookmarksList.appendChild(div);
    });
  }

  // =========================================================================
  // TTS AUDIO ENGINE (THIẾT KẾ ĐỒNG BỘ CHUẨN APP EPUBPRO)
  // =========================================================================

  /**
   * Khởi tạo kết nối lưu trữ kho giọng đọc AI và đồng bộ trạng thái
   */
  async initAiVoiceCatalog() {
    if (window.TtsVoiceStorage) {
      await window.TtsVoiceStorage.init();
      this.tts.downloadedVoiceIds = await window.TtsVoiceStorage.getDownloadedVoiceIds();
      if (this.tts.selectedAiVoiceId) {
        this.tts.downloadedVoiceIds.add(this.tts.selectedAiVoiceId);
      }
      this.updateVoiceBadgeCount();
      this.initTtsVoices();
      this.updateTtsUi();
    }
  }

  /**
   * Cập nhật số lượng giọng đọc AI đã tải về máy trên huy hiệu và thanh thống kê
   */
  updateVoiceBadgeCount() {
    const count = this.tts.downloadedVoiceIds ? this.tts.downloadedVoiceIds.size : 1;
    if (this.dom.aiVoiceBadgeCount) {
      this.dom.aiVoiceBadgeCount.textContent = count;
    }
    if (this.dom.barVoiceBadgeCount) {
      this.dom.barVoiceBadgeCount.textContent = count;
    }
    if (this.dom.voiceStatsInfo) {
      const totalMb = (count * 60.6).toFixed(1);
      this.dom.voiceStatsInfo.innerHTML = `
        <span>💾 Đã tải về: <strong>${count} / 25</strong> mô hình</span>
        <span>•</span>
        <span>Dung lượng đã lưu trữ: <strong>${totalMb} MB</strong></span>
      `;
    }
  }

  /**
   * Nạp danh mục giọng đọc AI Tiếng Việt vào các dropdown trình phát (cả Voice Bar và Full Player)
   * Loại bỏ hoàn toàn các giọng tiếng Anh mặc định của hệ điều hành
   */
  initTtsVoices() {
    const selects = [this.dom.ttsFullVoiceSelect, this.dom.ttsBarVoiceSelect].filter(Boolean);
    if (selects.length === 0) return;

    const catalog = window.TtsVoiceCatalog || [];
    const downloadedIds = this.tts.downloadedVoiceIds || new Set(["quang_minh", "ngoc_ngan"]);
    if (this.tts.selectedAiVoiceId) {
      downloadedIds.add(this.tts.selectedAiVoiceId);
    }

    // Đảm bảo có giọng được chọn hợp lệ
    if (!catalog.some(v => v.id === this.tts.selectedAiVoiceId)) {
      this.tts.selectedAiVoiceId = "quang_minh";
    }

    selects.forEach(select => {
      select.innerHTML = "";

      // Nhóm 1: Giọng đã tải về máy (Sẵn sàng Offline)
      const downloadedVoices = catalog.filter(v => downloadedIds.has(v.id));
      if (downloadedVoices.length > 0) {
        const groupDownloaded = document.createElement("optgroup");
        groupDownloaded.label = "⭐ Giọng AI Đã Tải Về";
        downloadedVoices.forEach(v => {
          const opt = document.createElement("option");
          opt.value = v.id;
          opt.textContent = `🎙️ ${v.displayName} (${v.region} - ${v.gender})`;
          if (v.id === this.tts.selectedAiVoiceId) opt.selected = true;
          groupDownloaded.appendChild(opt);
        });
        select.appendChild(groupDownloaded);
      }

      // Nhóm 2: Các giọng AI khác trong danh mục (Tải từ HuggingFace)
      const otherVoices = catalog.filter(v => !downloadedIds.has(v.id));
      if (otherVoices.length > 0) {
        const groupOther = document.createElement("optgroup");
        groupOther.label = "☁️ Giọng AI Từ HuggingFace";
        otherVoices.forEach(v => {
          const opt = document.createElement("option");
          opt.value = v.id;
          opt.textContent = `📥 ${v.displayName} (${v.region} - ${v.downloadSize})`;
          if (v.id === this.tts.selectedAiVoiceId) opt.selected = true;
          groupOther.appendChild(opt);
        });
        select.appendChild(groupOther);
      }

      // Tùy chọn mở nhanh kho giọng
      const optCatalog = document.createElement("option");
      optCatalog.value = "__open_catalog__";
      optCatalog.textContent = "⚙️ Quản lý & Tải thêm giọng AI...";
      select.appendChild(optCatalog);

      select.value = this.tts.selectedAiVoiceId;
    });
  }

  /**
   * Mở modal Kho Giọng Đọc AI Tiếng Việt tải về
   */
  openVoiceCatalogModal() {
    this.closeAllDrawers();
    if (this.dom.modalVoiceCatalog) {
      this.dom.modalVoiceCatalog.classList.add("active");
      if (this.dom.backdrop) this.dom.backdrop.classList.add("active");
      this.updateVoiceBadgeCount();
      this.renderVoiceCatalogCards("all");
    }
  }

  /**
   * Đóng modal Kho Giọng Đọc AI Tiếng Việt
   */
  closeVoiceCatalogModal() {
    this.closeAllDrawers();
  }

  /**
   * Render danh sách các Card giọng đọc AI theo bộ lọc
   *
   * @param {string} filter Tiêu chí lọc (all, recommended, downloaded, Bac, Nam, male, female)
   */
  renderVoiceCatalogCards(filter = "all") {
    const grid = this.dom.voiceCatalogGrid;
    if (!grid) return;

    grid.innerHTML = "";
    const catalog = window.TtsVoiceCatalog || [];
    const downloadedIds = this.tts.downloadedVoiceIds || new Set();

    let filtered = catalog;
    if (filter === "recommended") {
      filtered = catalog.filter(v => v.recommended);
    } else if (filter === "downloaded") {
      filtered = catalog.filter(v => downloadedIds.has(v.id));
    } else if (filter === "Bac") {
      filtered = catalog.filter(v => v.region.includes("Bắc"));
    } else if (filter === "Nam") {
      filtered = catalog.filter(v => v.region.includes("Nam") || v.region.includes("Hải Ngoại"));
    } else if (filter === "male") {
      filtered = catalog.filter(v => v.gender === "Nam");
    } else if (filter === "female") {
      filtered = catalog.filter(v => v.gender === "Nữ");
    }

    if (filtered.length === 0) {
      grid.innerHTML = `
        <div style="grid-column: 1 / -1; text-align: center; padding: 40px; color: var(--text-muted);">
          Không tìm thấy giọng đọc nào phù hợp với bộ lọc hiện tại.
        </div>
      `;
      return;
    }

    filtered.forEach(voice => {
      const isSelected = this.tts.selectedAiVoiceId === voice.id;
      // Nếu là giọng đang chọn hoặc có trong danh sách đã tải -> coi là đã sẵn sàng
      const isDownloaded = isSelected || downloadedIds.has(voice.id);
      const isPreviewing = this.tts.previewingVoiceId === voice.id;

      const card = document.createElement("div");
      card.className = `voice-card ${isSelected ? "active-selected" : ""}`;
      card.id = `voice-card-${voice.id}`;

      const avatarClass = voice.gender === "Nữ" ? "female" : "male";
      const initialLetter = voice.displayName.charAt(0);

      card.innerHTML = `
        <div class="voice-card-header">
          <div class="voice-avatar ${avatarClass}">
            ${initialLetter}
          </div>
          <div class="voice-header-text">
            <div class="voice-name">
              <span>${voice.displayName}</span>
              ${voice.recommended ? '<span class="voice-star-badge" title="Giọng đọc khuyên dùng">⭐</span>' : ''}
              ${isSelected ? '<span style="font-size: 0.7rem; color: var(--coral-text); font-weight: 700; margin-left: auto;">ĐANG CHỌN</span>' : ''}
            </div>
            <div class="voice-meta-tags">
              <span class="voice-tag ${voice.recommended ? 'highlight' : ''}">${voice.region}</span>
              <span class="voice-tag">${voice.gender}</span>
              <span class="voice-tag">${voice.downloadSize}</span>
            </div>
          </div>
        </div>

        <div class="voice-desc">
          ${voice.styleDesc}
        </div>

        <!-- Thanh tiến trình tải download -->
        <div class="voice-progress-container" id="progress-box-${voice.id}">
          <div class="voice-progress-labels">
            <span id="progress-text-${voice.id}">Đang tải ${voice.downloadSize}, có thể mất vài phút</span>
          </div>
          <div class="voice-progress-track">
            <div class="voice-progress-bar" id="progress-bar-${voice.id}"></div>
          </div>
        </div>

        <div class="voice-card-actions">
          <button class="voice-btn-preview" data-voice-id="${voice.id}" title="Nghe thử giọng mẫu">
            ${isPreviewing ? '⏸️ Dừng' : '🔊 Nghe thử'}
          </button>

          ${isDownloaded ? `
            <button class="voice-btn-download downloaded" data-voice-id="${voice.id}">
              ✓ ${isSelected ? "Đang dùng" : "Chọn đọc"}
            </button>
            <button class="voice-btn-delete" data-voice-id="${voice.id}" title="Xóa mô hình đã tải để giải phóng bộ nhớ" aria-label="Xóa mô hình ${voice.displayName}">
              🗑️
            </button>
          ` : `
            <button class="voice-btn-download" data-voice-id="${voice.id}">
              📥 Tải về (${voice.downloadSize})
            </button>
          `}
        </div>
      `;

      // Event listener cho nút Nghe thử
      const btnPreview = card.querySelector(".voice-btn-preview");
      btnPreview.addEventListener("click", () => {
        if (this.tts.previewingVoiceId === voice.id) {
          if (window.TtsVoiceStorage) window.TtsVoiceStorage.stopPreview();
          if (window.speechSynthesis) window.speechSynthesis.cancel();
          this.tts.previewingVoiceId = null;
          this.renderVoiceCatalogCards(filter);
        } else {
          this.tts.previewingVoiceId = voice.id;
          this.renderVoiceCatalogCards(filter);
          window.TtsVoiceStorage.previewVoice(
            voice.id,
            () => {},
            () => {
              this.tts.previewingVoiceId = null;
              this.renderVoiceCatalogCards(filter);
            }
          );
        }
      });

      // Event listener cho nút Tải về / Chọn đọc
      const btnDownload = card.querySelector(".voice-btn-download");
      btnDownload.addEventListener("click", async () => {
        if (isDownloaded) {
          // Đặt làm giọng đọc mặc định
          this.tts.selectedAiVoiceId = voice.id;
          this.tts.downloadedVoiceIds.add(voice.id);
          localStorage.setItem("epubpro_selected_ai_voice", voice.id);
          this.initTtsVoices();
          this.updateTtsUi();
          this.renderVoiceCatalogCards(filter);
          this.showToast(`Đã chọn giọng AI: ${voice.displayName}`);
          this.restartTtsWithNewVoice();
        } else {
          // Bắt đầu tải mô hình từ HuggingFace về máy
          btnDownload.disabled = true;
          btnDownload.textContent = "Đang tải...";
          const progressBox = card.querySelector(`#progress-box-${voice.id}`);
          if (progressBox) progressBox.classList.add("active");

          const success = await window.TtsVoiceStorage.downloadModel(voice.id);

          if (success) {
            this.tts.downloadedVoiceIds.add(voice.id);
            this.tts.selectedAiVoiceId = voice.id;
            localStorage.setItem("epubpro_selected_ai_voice", voice.id);
            this.updateVoiceBadgeCount();
            this.initTtsVoices();
            this.renderVoiceCatalogCards(filter);
            this.showToast(`Đã tải thành công giọng AI ${voice.displayName}`);
            this.restartTtsWithNewVoice();
          } else {
            this.showToast(`Chưa tải được giọng ${voice.displayName}. Hãy kiểm tra mạng và bảo đảm 'python server.py' đang chạy.`);
            if (progressBox) progressBox.classList.remove("active");
            btnDownload.disabled = false;
            btnDownload.textContent = `📥 Tải về (${voice.downloadSize})`;
          }
        }
      });

      // Event listener cho nút Xóa mô hình
      const btnDelete = card.querySelector(".voice-btn-delete");
      if (btnDelete) {
        btnDelete.addEventListener("click", async () => {
          const nextVoiceId = [...this.tts.downloadedVoiceIds].find(id => id !== voice.id);
          if (!nextVoiceId) {
            this.showToast("Đây là giọng cuối cùng trên máy. Hãy tải giọng khác trước khi xóa.");
            return;
          }
          if (confirm(`Xóa tệp giọng ${voice.displayName} (${voice.downloadSize}) khỏi máy? Muốn dùng lại phải tải lại từ đầu.`)) {
            if (!await window.TtsVoiceStorage.deleteModel(voice.id)) {
              this.showToast(`Chưa xóa được giọng ${voice.displayName}. Hãy mở trang trên máy đang chạy 'python server.py'.`);
              return;
            }
            this.tts.downloadedVoiceIds.delete(voice.id);
            if (this.tts.selectedAiVoiceId === voice.id) {
              this.tts.selectedAiVoiceId = nextVoiceId;
              localStorage.setItem("epubpro_selected_ai_voice", nextVoiceId);
              this.restartTtsWithNewVoice();
            }
            this.updateVoiceBadgeCount();
            this.initTtsVoices();
            this.renderVoiceCatalogCards(filter);
            this.showToast(`Đã xóa mô hình ${voice.displayName}`);
          }
        });
      }

      grid.appendChild(card);
    });
  }

  /**
   * Chia nội dung chương thành các đoạn đọc: khối lá, và chữ nằm lẫn cạnh khối con được bọc
   * trong span (không đổi textContent nên không lệch neo đọc). Thẻ br là ranh giới đoạn.
   * Thứ tự giữ đúng như trong sách.
   *
   * @returns {Array<{index: number, text: string, element: Element}>} Danh sách đoạn đọc.
   */
  prepareTtsChunks() {
    const container = this.getContentContainer();
    if (!container) return [];

    const chunks = [];
    const add = (el) => {
      let raw = el.textContent;
      if (el.querySelector("br")) {
        // br nằm sâu trong thẻ nội dòng: thay bằng khoảng trắng để hai dòng không dính chữ
        const copy = el.cloneNode(true);
        copy.querySelectorAll("br").forEach(br => br.replaceWith(" "));
        raw = copy.textContent;
      }
      const text = raw.replace(/\s+/g, " ").trim();
      if (text) chunks.push({ index: chunks.length, text, element: el });
    };
    const isBlock = node => node.nodeType === 1
      && (node.matches(TEXT_BLOCK_SELECTOR) || node.querySelector(TEXT_BLOCK_SELECTOR) !== null);

    const visit = (parent) => {
      let run = [];
      const flush = () => {
        const nodes = run;
        run = [];
        if (!nodes.some(n => (n.nodeType === 1 || n.nodeType === 3) && n.textContent.trim())) return;
        if (nodes.length === 1 && nodes[0].nodeType === 1 && nodes[0].namespaceURI === "http://www.w3.org/1999/xhtml") {
          add(nodes[0]);
          return;
        }
        const span = document.createElement("span");
        span.className = "tts-run";
        nodes[0].before(span);
        span.append(...nodes);
        add(span);
      };

      Array.from(parent.childNodes).forEach(node => {
        if (node.nodeType === 1 && (node.localName === "svg" || node.localName === "br")) {
          flush();
        } else if (isBlock(node)) {
          flush();
          if (node.querySelector(TEXT_BLOCK_SELECTOR) || node.querySelector(":scope > br")) visit(node);
          else add(node);
        } else {
          run.push(node);
        }
      });
      flush();
    };

    visit(container);
    this.textIndex = null;
    this.tts.chunks = chunks;
    return chunks;
  }

  /**
   * Tách một đoạn văn bản thành các câu nhỏ hơn để truyền qua luồng phát âm thanh liên tục
   *
   * @param {string} text Đoạn văn bản đầy đủ
   * @param {number} maxChars Độ dài tối đa cho mỗi câu
   * @return {Array<string>} Danh sách các câu ngắn
   */
  splitTextIntoSentences(text, maxChars = 160) {
    return splitIntoSpeechParts(text, maxChars);
  }

  /**
   * Xác định chỉ số đoạn văn (chunk) đầu tiên đang hiển thị trong tầm mắt trên màn hình đọc truyện
   * Giúp bắt đầu nghe giọng AI ngay lập tức tại vị trí mắt người dùng đang đọc
   *
   * @return {number} Chỉ số đoạn văn (0-based)
   */
  getFirstVisibleChunkIndex() {
    if (!this.tts.chunks || this.tts.chunks.length === 0) {
      this.prepareTtsChunks();
    }

    const isPaged = this.settings.readingMode === "paged";
    const line = isPaged ? 0 : this.getReadingLine();
    const index = this.tts.chunks.findIndex(chunk => {
      const rects = Array.from(chunk.element.getClientRects());
      return rects.some(rect => isPaged ? this.pageOf(rect) >= this.currentPageIndex : rect.bottom > line + 1);
    });
    // Từ trang này trở đi chỉ còn ảnh: lấy đoạn cuối thay vì nhảy về đầu chương
    return index >= 0 ? index : Math.max(0, this.tts.chunks.length - 1);
  }

  /**
   * Lật trang hoặc cuộn tới đoạn đang đọc. Đoạn trải nhiều trang mà trang hiện tại nằm trong đó
   * thì giữ nguyên, không lật lùi.
   *
   * @param {{element: Element}} chunk Đoạn đang đọc.
   */
  followTtsChunk(chunk) {
    if (this.settings.readingMode !== "paged") {
      chunk.element.scrollIntoView({ behavior: this.scrollBehavior(), block: "center" });
      return;
    }
    const pages = Array.from(chunk.element.getClientRects()).map(rect => this.pageOf(rect));
    if (pages.length === 0) return;
    const first = Math.min(...pages);
    if (this.currentPageIndex >= first && this.currentPageIndex <= Math.max(...pages)) return;
    if (first >= 0 && first < this.totalPagesInChapter) {
      this.goToPage(first, true);
    }
  }

  /**
   * Xử lý thay đổi giọng đọc AI Tiếng Việt từ dropdown
   * Đồng bộ giữa thanh Voice Bar và Full Player, cập nhật cache và phát tiếp bằng giọng mới
   *
   * @param {string} val Voice ID cần chọn
   */
  handleVoiceChange(val) {
    if (val === "__open_catalog__") {
      this.openVoiceCatalogModal();
      if (this.dom.ttsFullVoiceSelect) this.dom.ttsFullVoiceSelect.value = this.tts.selectedAiVoiceId;
      if (this.dom.ttsBarVoiceSelect) this.dom.ttsBarVoiceSelect.value = this.tts.selectedAiVoiceId;
      return;
    }
    this.tts.selectedAiVoiceId = val;
    this.tts.downloadedVoiceIds.add(val);
    localStorage.setItem("epubpro_selected_ai_voice", val);
    const catalog = window.TtsVoiceCatalog || [];
    const model = catalog.find(v => v.id === val);
    if (model) {
      this.showToast(`Đã chọn giọng AI: ${model.displayName}`);
    }
    this.updateTtsUi();
    this.restartTtsWithNewVoice();
  }

  /**
   * Hủy âm thanh giọng cũ; đang phát thì đọc lại đoạn hiện tại bằng giọng mới (thử lại máy chủ).
   */
  restartTtsWithNewVoice() {
    this.cancelTtsAudio();
    this.tts.useWebSpeech = false;
    this.tts.audioKey = "";
    if (this.tts.isPlaying) {
      this.playTtsChunk(this.tts.currentChunkIndex);
    }
  }

  /**
   * Xử lý thay đổi tốc độ đọc. Câu đang phát đổi tốc độ ngay, các câu sau được tổng hợp theo tốc độ mới.
   *
   * @param {number} speed Tốc độ phát (0.75 - 2.0)
   */
  handleSpeedChange(speed) {
    this.tts.speed = speed;
    if (this.dom.ttsFullSpeedSelect) this.dom.ttsFullSpeedSelect.value = String(speed);
    if (this.dom.ttsBarSpeedSelect) this.dom.ttsBarSpeedSelect.value = String(speed);
    if (this.tts.isPlaying) {
      if (!this.tts.useWebSpeech && this.audioPlayer && !this.audioPlayer.paused) {
        // Câu đang phát đã được máy chủ tổng hợp theo tốc độ cũ nên chỉ bù phần chênh lệch
        this.audioPlayer.playbackRate = speed / this.tts.audioSpeed;
        this.tts.audioKey = `${this.tts.selectedAiVoiceId}|${speed}`;
      } else {
        this.playTtsChunk(this.tts.currentChunkIndex);
      }
    }
  }

  /**
   * Bắt đầu phát âm thanh TTS cho chương sách hiện tại
   *
   * @param {number} chunkIndex Chỉ số đoạn văn bắt đầu đọc
   * @param {boolean} openFullPlayer Có mở giao diện toàn màn hình không
   */
  startTts(chunkIndex = 0, openFullPlayer = false) {
    if (!this.book) {
      this.showToast("Vui lòng mở một cuốn sách trước khi phát audio");
      return;
    }

    if (this.tts.chunks.length === 0) {
      this.prepareTtsChunks();
    }

    if (this.tts.chunks.length === 0) {
      this.showToast("Không tìm thấy đoạn văn nào để đọc trong chương này");
      return;
    }

    // Phiên phát mới: thử lại máy chủ AI trước khi dùng giọng máy
    this.tts.useWebSpeech = false;

    if (openFullPlayer) {
      this.openFullTtsPlayer();
    } else {
      this.dom.ttsMiniBar.classList.add("active");
    }

    this.playTtsChunk(chunkIndex);
  }

  /**
   * Vô hiệu mọi callback của luồng phát cũ và dừng âm thanh đang chạy.
   *
   * @returns {number} Mã phiên phát mới.
   */
  cancelTtsAudio() {
    this.tts.session++;
    clearTimeout(this.tts.retryTimer);
    this.audioPlayer.onplay = null;
    this.audioPlayer.onended = null;
    this.audioPlayer.onerror = null;
    try {
      this.audioPlayer.pause();
    } catch (e) {}
    if (this.tts.synth) {
      try {
        this.tts.synth.cancel();
      } catch (e) {}
    }
    return this.tts.session;
  }

  /**
   * Phát âm thanh cho một đoạn văn (TtsChunk)
   * Sử dụng Audio Engine trực tiếp đảm bảo phát âm tiếng Việt chuẩn 100%
   *
   * @param {number} chunkIndex Chỉ số đoạn văn
   */
  playTtsChunk(chunkIndex) {
    if (!this.book) return;
    if (this.tts.chunks.length === 0) {
      this.prepareTtsChunks();
    }

    const session = this.cancelTtsAudio();
    this.tts.started = true;
    this.tts.needsRestart = false;

    if (chunkIndex >= this.tts.chunks.length) {
      if (this.tts.sleepTimerMode === "chapter") {
        this.stopTts();
        this.showToast("Đã đọc xong chương. Hẹn giờ tắt kết thúc.");
        return;
      }
      if (this.currentChapterIndex < this.book.chapters.length - 1) {
        this.tts.autoAdvancing = true;
        this.nextChapter();
        this.tts.autoAdvancing = false;
        this.playTtsChunk(0);
      } else {
        this.stopTts();
        this.showToast("Đã đọc xong toàn bộ tác phẩm");
      }
      return;
    }

    if (chunkIndex < 0) chunkIndex = 0;
    this.tts.currentChunkIndex = chunkIndex;
    const chunk = this.tts.chunks[chunkIndex];
    if (!chunk) return;

    // Đồng bộ Highlight trên giao diện đọc
    this.highlightTtsChunk(chunk);

    // Tự động lật trang hoặc cuộn đến đoạn văn đang đọc
    this.followTtsChunk(chunk);

    // Tách đoạn văn thành các câu ngắn để stream âm thanh mượt mà
    this.subChunks = this.splitTextIntoSentences(chunk.text, 160);
    this.currentSubChunkIndex = 0;
    this.tts.isPlaying = true;

    // Phát câu đầu tiên
    this.playCurrentSubChunk(chunkIndex, session);
  }

  /**
   * @param {{element: Element}} chunk Đoạn cần tô sáng.
   */
  highlightTtsChunk(chunk) {
    document.querySelectorAll(".tts-active-paragraph").forEach(el => el.classList.remove("tts-active-paragraph"));
    chunk.element.classList.add("tts-active-paragraph");
  }

  /**
   * Phát câu âm thanh nhỏ trong đoạn văn hiện tại
   *
   * @param {number} chunkIndex Chỉ số đoạn văn cha
   * @param {number} session Mã phiên phát
   */
  playCurrentSubChunk(chunkIndex, session) {
    const chunk = this.tts.chunks[chunkIndex];
    if (!chunk || session !== this.tts.session) return;

    // Nếu đã phát hết toàn bộ các câu trong đoạn này -> chuyển sang đoạn tiếp theo
    if (this.currentSubChunkIndex >= this.subChunks.length) {
      this.playTtsChunk(chunkIndex + 1);
      return;
    }

    const subText = this.subChunks[this.currentSubChunkIndex];
    this.updateTtsUi(chunk);

    if (this.tts.useWebSpeech) {
      this.fallbackPlayWebSpeech(subText, chunkIndex, session);
      return;
    }

    const voiceId = this.tts.selectedAiVoiceId || "ngoc_ngan";
    // Tạo URL âm thanh tiếng Việt gọi trực tiếp đến local server /api/tts
    const audioUrl = window.TtsVoiceStorage
      ? window.TtsVoiceStorage.getTtsAudioUrl(subText, voiceId, this.tts.speed)
      : `http://127.0.0.1:8080/api/tts?text=${encodeURIComponent(subText)}&voice=${encodeURIComponent(voiceId)}&speed=${this.tts.speed}`;

    this.startServerAudio(audioUrl, chunkIndex, session, 0);
  }

  /**
   * Phát một câu từ máy chủ; lỗi thì thử lại đúng một lần sau 1,5 giây rồi chuyển sang giọng máy.
   *
   * @param {string} audioUrl Đường dẫn âm thanh.
   * @param {number} chunkIndex Chỉ số đoạn văn cha.
   * @param {number} session Mã phiên phát.
   * @param {number} attempt Số lần đã thử lại.
   */
  startServerAudio(audioUrl, chunkIndex, session, attempt) {
    if (session !== this.tts.session) return;
    // Lần thử lại dùng URL cũ, trong khi người dùng có thể đã đổi tốc độ
    const speed = parseFloat(new URL(audioUrl).searchParams.get("speed")) || 1;
    this.audioPlayer.src = audioUrl;
    this.audioPlayer.playbackRate = this.tts.speed / speed;
    this.tts.audioSpeed = speed;
    this.tts.audioKey = `${this.tts.selectedAiVoiceId}|${this.tts.speed}`;
    this.playServerAudio(audioUrl, chunkIndex, session, attempt);
  }

  /**
   * Gắn sự kiện cho audio đang nạp và phát; dùng cả khi tiếp tục sau tạm dừng.
   *
   * @param {string} audioUrl Đường dẫn âm thanh.
   * @param {number} chunkIndex Chỉ số đoạn văn cha.
   * @param {number} session Mã phiên phát.
   * @param {number} attempt Số lần đã thử lại.
   */
  playServerAudio(audioUrl, chunkIndex, session, attempt) {
    let failed = false;
    const fail = () => {
      // onerror và play().catch cùng báo một lỗi nên chỉ xử lý lần đầu
      if (failed || session !== this.tts.session) return;
      failed = true;
      if (attempt < 1) {
        this.tts.retryTimer = setTimeout(() => this.startServerAudio(audioUrl, chunkIndex, session, attempt + 1), 1500);
      } else {
        this.tts.audioKey = "";
        this.switchToDeviceVoice(chunkIndex, session);
      }
    };

    this.audioPlayer.onplay = () => {
      if (session !== this.tts.session) return;
      this.tts.isPlaying = true;
      this.updateTtsUi(this.tts.chunks[chunkIndex]);
    };
    this.audioPlayer.onended = () => {
      if (session !== this.tts.session || !this.tts.isPlaying) return;
      this.currentSubChunkIndex++;
      this.playCurrentSubChunk(chunkIndex, session);
    };
    this.audioPlayer.onerror = fail;

    const playPromise = this.audioPlayer.play();
    if (playPromise !== undefined) {
      playPromise.catch(err => {
        if (session !== this.tts.session || err.name === "AbortError") return;
        if (err.name === "NotAllowedError") {
          this.haltTts("Trình duyệt chặn tự phát âm thanh. Bấm phát để tiếp tục.");
        } else {
          fail();
        }
      });
    }
  }

  /**
   * Đưa trình phát về trạng thái tạm dừng và báo lý do.
   *
   * @param {string} message Thông báo cho người dùng.
   */
  haltTts(message) {
    this.tts.session++;
    this.tts.isPlaying = false;
    this.updateTtsUi();
    this.showToast(message);
  }

  /**
   * Tìm giọng tiếng Việt chạy ngay trên máy (không gửi nội dung sách ra ngoài).
   *
   * @returns {Promise<SpeechSynthesisVoice|null>} Giọng cục bộ, hoặc null nếu không có.
   */
  getLocalVietnameseVoice() {
    const synth = this.tts.synth;
    if (!synth) return Promise.resolve(null);
    const pick = () => synth.getVoices().find(v => v.localService === true
      && (/^vi([-_]|$)/i.test(v.lang) || /vietnam/i.test(v.name || ""))) || null;
    if (synth.getVoices().length > 0) return Promise.resolve(pick());

    // Danh sách giọng có thể rỗng cho tới sự kiện voiceschanged
    return new Promise(resolve => {
      let timer = null;
      const done = () => {
        clearTimeout(timer);
        synth.removeEventListener("voiceschanged", done);
        resolve(pick());
      };
      timer = setTimeout(done, 1500);
      synth.addEventListener("voiceschanged", done);
    });
  }

  /**
   * Máy chủ lỗi: chuyển sang giọng máy cho phần còn lại của phiên phát, hoặc tạm dừng nếu không có.
   *
   * @param {number} chunkIndex Chỉ số đoạn văn cha.
   * @param {number} session Mã phiên phát.
   */
  async switchToDeviceVoice(chunkIndex, session) {
    const voice = await this.getLocalVietnameseVoice();
    if (session !== this.tts.session) return;
    if (!voice) {
      this.haltTts("Không kết nối được máy chủ giọng đọc và máy không có giọng tiếng Việt ngoại tuyến. Hãy chạy 'python server.py' rồi bấm phát lại.");
      return;
    }
    this.tts.useWebSpeech = true;
    this.showToast("Không kết nối được máy chủ giọng đọc, đang dùng giọng tiếng Việt của máy");
    this.fallbackPlayWebSpeech(this.subChunks[this.currentSubChunkIndex], chunkIndex, session);
  }

  /**
   * Phương thức dự phòng sử dụng Web Speech API khi máy chủ AI không phản hồi
   *
   * @param {string} text Nội dung cần đọc
   * @param {number} chunkIndex Chỉ số đoạn văn
   * @param {number} session Mã phiên phát
   */
  async fallbackPlayWebSpeech(text, chunkIndex, session) {
    const voice = await this.getLocalVietnameseVoice();
    if (session !== this.tts.session) return;
    if (!voice) {
      this.haltTts("Máy không có giọng tiếng Việt ngoại tuyến");
      return;
    }

    const utterance = new SpeechSynthesisUtterance(text);
    utterance.rate = this.tts.speed;

    const catalog = window.TtsVoiceCatalog || [];
    const currentModel = catalog.find(v => v.id === this.tts.selectedAiVoiceId) || catalog[0];

    utterance.pitch = currentModel && currentModel.gender === "Nữ" ? 1.15 : 0.95;
    utterance.voice = voice;
    utterance.lang = voice.lang;

    utterance.onend = () => {
      if (session !== this.tts.session || !this.tts.isPlaying) return;
      this.currentSubChunkIndex++;
      this.playCurrentSubChunk(chunkIndex, session);
    };
    utterance.onerror = () => {
      if (session !== this.tts.session) return;
      this.haltTts("Giọng đọc của máy bị gián đoạn. Bấm phát để tiếp tục.");
    };

    this.tts.utterance = utterance;
    this.tts.synth.speak(utterance);
  }

  /**
   * Đồng bộ trình phát sau khi nội dung được dựng lại.
   *
   * @param {boolean} chapterChanged true nếu đã sang chương hoặc sách khác.
   */
  syncTtsAfterRender(chapterChanged) {
    if (!this.tts.started) return;

    if (!chapterChanged) {
      const chunk = this.tts.chunks[this.tts.currentChunkIndex];
      if (chunk && !this.tts.needsRestart) this.highlightTtsChunk(chunk);
      return;
    }

    this.cancelTtsAudio();
    this.subChunks = [];
    this.tts.currentChunkIndex = 0;
    if (this.tts.autoAdvancing) return;

    if (this.tts.isPlaying && this.tts.chunks.length > 0) {
      this.playTtsChunk(this.getFirstVisibleChunkIndex());
    } else {
      this.tts.isPlaying = false;
      this.tts.needsRestart = true;
      this.updateTtsUi();
    }
  }

  updateTtsUi(chunk = null) {
    const curChunk = chunk || this.tts.chunks[this.tts.currentChunkIndex] || { text: "" };
    const curIdx = this.tts.currentChunkIndex;
    const total = this.tts.chunks.length || 1;

    const catalog = window.TtsVoiceCatalog || [];
    const currentModel = catalog.find(v => v.id === this.tts.selectedAiVoiceId) || { displayName: "Quang Minh" };

    // Đồng bộ giá trị dropdown Giọng AI với model đang chọn ở cả 2 nơi
    if (this.dom.ttsFullVoiceSelect && this.dom.ttsFullVoiceSelect.value !== this.tts.selectedAiVoiceId) {
      this.dom.ttsFullVoiceSelect.value = this.tts.selectedAiVoiceId;
    }
    if (this.dom.ttsBarVoiceSelect && this.dom.ttsBarVoiceSelect.value !== this.tts.selectedAiVoiceId) {
      this.dom.ttsBarVoiceSelect.value = this.tts.selectedAiVoiceId;
    }
    if (this.dom.ttsBarSpeedSelect) {
      this.dom.ttsBarSpeedSelect.value = String(this.tts.speed);
    }

    // Voice Reader Bar UI
    if (this.dom.ttsBarChunkBadge) {
      this.dom.ttsBarChunkBadge.textContent = `${curIdx + 1} / ${total}`;
      this.dom.ttsBarChunkBadge.title = `Đoạn ${curIdx + 1} / ${total}`;
    }
    if (this.dom.ttsBarVoiceLabel) {
      this.dom.ttsBarVoiceLabel.textContent = `Giọng: ${currentModel.displayName}`;
    }
    if (this.dom.ttsBarVisualizer) {
      this.dom.ttsBarVisualizer.classList.toggle("playing", this.tts.isPlaying);
    }
    if (this.dom.ttsMiniText) {
      this.dom.ttsMiniText.textContent = curChunk.text || "Đang đọc...";
    }
    if (this.dom.ttsMiniStatusText) {
      this.dom.ttsMiniStatusText.textContent = this.tts.isPlaying ? `ĐANG PHÁT • ${currentModel.displayName}` : "TẠM DỪNG";
    }
    const pauseIcon = "M6 19h4V5H6v14zm8-14v14h4V5h-4z";
    const playIcon = "M8 5v14l11-7z";
    if (this.dom.ttsMiniPlayIcon) {
      this.dom.ttsMiniPlayIcon.setAttribute("d", this.tts.isPlaying ? pauseIcon : playIcon);
    }

    // Full Player UI
    if (this.dom.ttsFullBookTitle && this.book) {
      this.dom.ttsFullBookTitle.textContent = this.book.title;
      this.dom.ttsFullBookAuthor.textContent = this.book.author || "Khuyết danh";
      const curChap = this.book.chapters[this.currentChapterIndex];
      this.dom.ttsFullChapterTitle.textContent = curChap ? curChap.title : "";
    }
    if (this.dom.ttsFullChunkInfo) {
      this.dom.ttsFullChunkInfo.textContent = `Đoạn ${curIdx + 1} / ${total} • Giọng: ${currentModel.displayName}`;
    }
    if (this.dom.ttsFullParagraphText) {
      this.dom.ttsFullParagraphText.textContent = curChunk.text || "";
    }
    if (this.dom.ttsFullPlayIcon) {
      this.dom.ttsFullPlayIcon.setAttribute("d", this.tts.isPlaying ? pauseIcon : playIcon);
    }

    if (this.dom.ttsAudioVisualizer) {
      this.dom.ttsAudioVisualizer.classList.toggle("playing", this.tts.isPlaying);
    }

    if (this.dom.ttsFullSeekSlider) {
      const percent = Math.min(100, Math.round(((curIdx + 1) / total) * 100));
      this.dom.ttsFullSeekSlider.value = percent;

      const elapsedSec = Math.round((curIdx * 6) / this.tts.speed);
      const totalSec = Math.round((total * 6) / this.tts.speed);
      const fmtTime = (s) => {
        const m = Math.floor(s / 60);
        const sec = s % 60;
        return `${m < 10 ? "0" : ""}${m}:${sec < 10 ? "0" : ""}${sec}`;
      };

      if (this.dom.ttsFullTimeCurrent) this.dom.ttsFullTimeCurrent.textContent = fmtTime(elapsedSec);
      if (this.dom.ttsFullTimeTotal) this.dom.ttsFullTimeTotal.textContent = fmtTime(totalSec);
    }
  }

  /**
   * Tạm dừng giọng máy chủ lẫn giọng máy.
   */
  pauseTts() {
    if (!this.tts.isPlaying) return;
    this.cancelTtsAudio();
    this.tts.isPlaying = false;
    this.updateTtsUi();
  }

  /**
   * Phát tiếp từ câu đang dừng; nếu đã đổi chương khi tạm dừng thì đọc từ đoạn đang thấy.
   */
  resumeTts() {
    if (this.tts.isPlaying || !this.book) return;

    if (this.tts.needsRestart) {
      this.playTtsChunk(this.getFirstVisibleChunkIndex());
      return;
    }
    if (this.subChunks.length === 0) {
      this.playTtsChunk(this.tts.currentChunkIndex);
      return;
    }

    const session = this.cancelTtsAudio();
    const chunkIndex = this.tts.currentChunkIndex;
    this.tts.isPlaying = true;
    const canContinue = !this.tts.useWebSpeech
      && this.tts.audioKey === `${this.tts.selectedAiVoiceId}|${this.tts.speed}`
      && !this.audioPlayer.error && !this.audioPlayer.ended && this.audioPlayer.getAttribute("src");

    if (canContinue) {
      this.updateTtsUi();
      this.playServerAudio(this.audioPlayer.src, chunkIndex, session, 0);
    } else {
      this.playCurrentSubChunk(chunkIndex, session);
    }
  }

  toggleTtsPlayPause() {
    if (this.tts.isPlaying) {
      this.pauseTts();
    } else {
      this.resumeTts();
    }
  }

  stopTts() {
    this.cancelTtsAudio();
    // Gỡ src bằng removeAttribute: gán src = "" sẽ kích hoạt onerror
    this.audioPlayer.removeAttribute("src");
    this.audioPlayer.load();
    this.tts.isPlaying = false;
    this.tts.started = false;
    this.tts.needsRestart = false;
    this.tts.useWebSpeech = false;
    this.tts.audioKey = "";
    this.subChunks = [];
    this.currentSubChunkIndex = 0;
    document.querySelectorAll(".tts-active-paragraph").forEach(el => el.classList.remove("tts-active-paragraph"));
    if (this.dom.ttsMiniBar) this.dom.ttsMiniBar.classList.remove("active");
    if (this.dom.ttsFullPlayer) this.dom.ttsFullPlayer.classList.remove("active");
    if (this.dom.ttsAudioVisualizer) this.dom.ttsAudioVisualizer.classList.remove("playing");
    if (this.dom.ttsBarVisualizer) this.dom.ttsBarVisualizer.classList.remove("playing");
    if (this.dom.ttsFloatPopover) this.dom.ttsFloatPopover.classList.remove("active");
    if (this.tts.sleepTimerId) {
      clearTimeout(this.tts.sleepTimerId);
      this.tts.sleepTimerId = null;
    }
  }

  /**
   * Khởi tạo cơ chế kéo thả tự do (Draggable) cho Floating Audio Widget
   * Cho phép người dùng di chuyển thanh điều khiển giọng đọc đến bất kỳ vị trí nào trên màn hình
   * để không bị che khuất văn bản truyện, đồng thời ghi nhớ vị trí người dùng đã chọn
   */
  initTtsFloatingDraggable() {
    const el = this.dom.ttsMiniBar;
    if (!el) return;

    // Khôi phục vị trí đã lưu nếu có
    const savedPos = localStorage.getItem("epubpro_tts_floating_pos");
    if (savedPos) {
      try {
        const { left, top } = JSON.parse(savedPos);
        const vw = window.innerWidth;
        const vh = window.innerHeight;
        if (left >= 0 && left < vw - 80 && top >= 0 && top < vh - 40) {
          el.style.left = `${left}px`;
          el.style.top = `${top}px`;
          el.style.right = "auto";
          el.style.bottom = "auto";
          el.style.transform = "none";
        }
      } catch (e) {}
    }

    let isDragging = false;
    let startX = 0;
    let startY = 0;
    let initialLeft = 0;
    let initialTop = 0;
    let hasMoved = false;

    const onStart = (clientX, clientY, target) => {
      // Không kích hoạt kéo thả nếu click vào nút, dropdown hoặc bên trong popover
      if (target.closest("button") || target.closest("select") || target.closest(".tts-float-popover")) {
        return;
      }

      isDragging = true;
      hasMoved = false;
      startX = clientX;
      startY = clientY;

      const rect = el.getBoundingClientRect();
      initialLeft = rect.left;
      initialTop = rect.top;

      el.style.left = `${rect.left}px`;
      el.style.top = `${rect.top}px`;
      el.style.right = "auto";
      el.style.bottom = "auto";
      el.style.transform = "none";
      el.classList.add("is-dragging");
    };

    const onMove = (clientX, clientY) => {
      if (!isDragging) return;

      const deltaX = clientX - startX;
      const deltaY = clientY - startY;

      if (Math.abs(deltaX) > 3 || Math.abs(deltaY) > 3) {
        hasMoved = true;
      }

      const rect = el.getBoundingClientRect();
      const vw = window.innerWidth;
      const vh = window.innerHeight;

      // Giới hạn trong viewport an toàn
      const newLeft = Math.max(8, Math.min(vw - rect.width - 8, initialLeft + deltaX));
      const newTop = Math.max(8, Math.min(vh - rect.height - 8, initialTop + deltaY));

      el.style.left = `${newLeft}px`;
      el.style.top = `${newTop}px`;

      // Tự động flip popover nếu widget bị kéo lên sát mép trên màn hình
      if (this.dom.ttsFloatPopover) {
        if (newTop < 190) {
          this.dom.ttsFloatPopover.classList.add("flip-down");
        } else {
          this.dom.ttsFloatPopover.classList.remove("flip-down");
        }
      }
    };

    const onEnd = () => {
      if (!isDragging) return;
      isDragging = false;
      el.classList.remove("is-dragging");

      if (hasMoved) {
        const rect = el.getBoundingClientRect();
        try {
          localStorage.setItem("epubpro_tts_floating_pos", JSON.stringify({
            left: Math.round(rect.left),
            top: Math.round(rect.top)
          }));
        } catch (e) {}
      }
    };

    // Sự kiện chuột máy tính
    el.addEventListener("mousedown", (e) => {
      if (e.button !== 0) return;
      onStart(e.clientX, e.clientY, e.target);

      const onMouseMove = (moveEvent) => onMove(moveEvent.clientX, moveEvent.clientY);
      const onMouseUp = () => {
        onEnd();
        window.removeEventListener("mousemove", onMouseMove);
        window.removeEventListener("mouseup", onMouseUp);
      };

      window.addEventListener("mousemove", onMouseMove);
      window.addEventListener("mouseup", onMouseUp);
    });

    // Sự kiện cảm ứng thiết bị di động
    el.addEventListener("touchstart", (e) => {
      if (e.touches.length !== 1) return;
      const touch = e.touches[0];
      onStart(touch.clientX, touch.clientY, e.target);
    }, { passive: true });

    window.addEventListener("touchmove", (e) => {
      if (!isDragging || e.touches.length !== 1) return;
      const touch = e.touches[0];
      onMove(touch.clientX, touch.clientY);
    }, { passive: true });

    window.addEventListener("touchend", () => {
      if (isDragging) onEnd();
    });

    // Toggle popover cài đặt giọng & tốc độ
    if (this.dom.ttsFloatSettingsBtn) {
      this.dom.ttsFloatSettingsBtn.addEventListener("click", (e) => {
        e.stopPropagation();
        if (this.dom.ttsFloatPopover) {
          const rect = el.getBoundingClientRect();
          if (rect.top < 190) {
            this.dom.ttsFloatPopover.classList.add("flip-down");
          } else {
            this.dom.ttsFloatPopover.classList.remove("flip-down");
          }
          this.dom.ttsFloatPopover.classList.toggle("active");
        }
      });
    }

    if (this.dom.ttsPopoverCloseBtn) {
      this.dom.ttsPopoverCloseBtn.addEventListener("click", (e) => {
        e.stopPropagation();
        if (this.dom.ttsFloatPopover) {
          this.dom.ttsFloatPopover.classList.remove("active");
        }
      });
    }

    // Đóng popover khi nhấp ra ngoài
    document.addEventListener("click", (e) => {
      if (this.dom.ttsFloatPopover && this.dom.ttsFloatPopover.classList.contains("active")) {
        if (!el.contains(e.target)) {
          this.dom.ttsFloatPopover.classList.remove("active");
        }
      }
    });
  }

  openFullTtsPlayer() {
    if (!this.book) {
      this.showToast("Chưa có cuốn sách nào được mở");
      return;
    }
    if (!this.tts.isPlaying && this.tts.chunks.length === 0) {
      this.startTts(0, true);
      return;
    }
    this.closeAllDrawers();
    this.dom.ttsFullPlayer.classList.add("active");
    this.tts.isFullPlayerOpen = true;
    if (this.dom.ttsFullVoiceSelect) {
      this.dom.ttsFullVoiceSelect.value = this.tts.selectedAiVoiceId;
    }
    this.updateTtsUi();
  }

  closeFullTtsPlayer() {
    this.dom.ttsFullPlayer.classList.remove("active");
    this.tts.isFullPlayerOpen = false;
  }

  setTtsSleepTimer(option) {
    if (this.tts.sleepTimerId) {
      clearTimeout(this.tts.sleepTimerId);
      this.tts.sleepTimerId = null;
    }
    this.tts.sleepTimerMode = option;

    if (option === "off") {
      this.showToast("Đã tắt hẹn giờ");
      return;
    }

    if (option === "chapter") {
      this.showToast("Sẽ dừng đọc khi hết chương này");
      return;
    }

    const minutes = parseInt(option, 10);
    if (!isNaN(minutes)) {
      this.tts.sleepTimerId = setTimeout(() => {
        this.stopTts();
        this.showToast(`Hẹn giờ ${minutes} phút đã hoàn tất. Đã dừng đọc.`);
      }, minutes * 60 * 1000);
      this.showToast(`Đã hẹn giờ dừng đọc sau ${minutes} phút`);
    }
  }

  showToast(message) {
    this.dom.toast.textContent = message;
    this.dom.toast.classList.add("show");
    clearTimeout(this.toastTimer);
    this.toastTimer = setTimeout(() => {
      this.dom.toast.classList.remove("show");
    }, Math.max(2800, message.length * 60));
  }

  closeAllDrawers() {
    this.dom.backdrop.classList.remove("active");
    this.dom.drawerToc.classList.remove("active");
    this.dom.drawerSettings.classList.remove("active");
    this.dom.modalUpload.classList.remove("active");
    this.dom.modalBookmarks.classList.remove("active");
    if (this.dom.modalLibrary) {
      this.dom.modalLibrary.classList.remove("active");
    }
    if (this.dom.modalVoiceCatalog) {
      this.dom.modalVoiceCatalog.classList.remove("active");
    }
    if (this.dom.ttsFullPlayer) {
      this.dom.ttsFullPlayer.classList.remove("active");
    }
    this.tts.isFullPlayerOpen = false;
    // Chỉ dừng nghe thử khi đang nghe thử: stopPreview hủy luôn speechSynthesis của trình đọc
    if (window.TtsVoiceStorage && (this.tts.previewingVoiceId || window.TtsVoiceStorage.currentPreviewAudio)) {
      window.TtsVoiceStorage.stopPreview();
    }
    this.tts.previewingVoiceId = null;
  }

  openDrawer(drawerEl) {
    this.closeAllDrawers();
    this.dom.backdrop.classList.add("active");
    drawerEl.classList.add("active");
  }

  openLibrary() {
    this.closeAllDrawers();
    this.dom.backdrop.classList.add("active");
    this.dom.modalLibrary.classList.add("active");
    this.renderLibrary();
  }

  /**
   * Xử lý file EPUB được tải lên
   */
  async handleFile(file) {
    if (!file) return;
    if (!file.name.toLowerCase().endsWith(".epub")) {
      this.showToast("Vui lòng chọn tệp định dạng .epub");
      return;
    }

    this.showToast("Đang giải nén và phân tích sách EPUB...");
    this.dom.fileInput.value = "";
    try {
      const parsedBook = await new EpubParser().parse(file);
      if (parsedBook.chapters.length === 0) {
        throw new Error("Tệp không có chương nào đọc được");
      }

      // Nhập lại đúng cuốn cũ thì ghi đè để giữ tiến độ; cuốn khác mà trùng tên thì thêm số vào tên
      // vì lịch sử và dấu trang được lưu theo tên sách
      const existing = this.customBooks.find(b => isSameBook(b, parsedBook));
      parsedBook.id = existing ? existing.id : `book-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;
      parsedBook.sourceTitle = parsedBook.title;
      if (existing) {
        parsedBook.title = existing.title;
      } else {
        for (let n = 2; this.customBooks.some(b => b.title === parsedBook.title); n++) {
          parsedBook.title = `${parsedBook.sourceTitle} (${n})`;
        }
      }
      parsedBook.tag = "EPUB Cá nhân";
      parsedBook.coverGradient = (existing && existing.coverGradient) || DEFAULT_COVER_GRADIENT;
      const missing = parsedBook.missingChapters
        ? ` Thiếu ${parsedBook.missingChapters} chương không tìm thấy trong tệp.`
        : "";

      // Lưu sách vào IndexedDB
      const saved = await this.storage.saveBook(parsedBook);

      // Cập nhật mảng local
      if (existing) {
        this.customBooks[this.customBooks.indexOf(existing)] = parsedBook;
      } else {
        this.customBooks.unshift(parsedBook);
      }

      // Mở sách ngay
      this.loadBook(parsedBook, false);
      if (saved) localStorage.setItem("epubpro_last_book_id", parsedBook.id);
      this.renderLibrary();
      this.closeAllDrawers();
      this.showToast(saved
        ? `Đã thêm "${parsedBook.title}" vào Kệ Sách!${missing}`
        : `Không lưu được "${parsedBook.title}" vào trình duyệt; sách sẽ mất khi tải lại trang.${missing}`);
    } catch (err) {
      console.error(err);
      this.showToast(`Lỗi mở sách: ${err.message}`);
    }
  }

  /**
   * Thiết lập toàn bộ sự kiện lắng nghe (Keyboard, Click, Gestures)
   */
  bindEvents() {
    // Bấm vào vùng đọc: liên kết, lật trang hoặc ẩn/hiện thanh điều khiển
    this.dom.stage.addEventListener("click", (e) => this.handleStageClick(e));

    this.dom.viewportScroll.addEventListener("scroll", () => this.handleScroll(), { passive: true });

    // Kéo chọn chữ hoặc focus có thể làm khung overflow:hidden tự cuộn ngang
    [this.dom.app, this.dom.stage, this.dom.viewportPaged].forEach(el => {
      el.addEventListener("scroll", () => {
        el.scrollLeft = 0;
        el.scrollTop = 0;
      });
    });
    this.dom.pagedContainer.addEventListener("focusin", (e) => {
      if (!e.target.matches(":focus-visible")) return;
      const rect = e.target.getClientRects()[0];
      if (rect && this.pageOf(rect) !== this.currentPageIndex) this.goToPage(this.pageOf(rect), false);
    });

    window.addEventListener("pagehide", () => this.flushSave());
    document.addEventListener("visibilitychange", () => {
      if (document.visibilityState === "hidden") this.flushSave();
    });

    // Chiều cao thanh dưới thay đổi theo màn hình nên đo thật để chữ không bị che
    if (window.ResizeObserver) {
      new ResizeObserver(() => {
        const height = this.dom.bottombar.offsetHeight;
        if (!height) return;
        document.documentElement.style.setProperty("--bottom-bar-height", `${height}px`);
        this.relayout();
      }).observe(this.dom.bottombar);
    }

    // Nút lật trang
    this.dom.btnPrevPage.addEventListener("click", () => this.prevPage());
    this.dom.btnNextPage.addEventListener("click", () => this.nextPage());

    // Nút chuyển chương
    this.dom.btnPrevChapter.addEventListener("click", () => this.prevChapter());
    this.dom.btnNextChapter.addEventListener("click", () => this.nextChapter());

    // Thanh trượt tiến độ sách: kéo chỉ xem trước %, thả mới nhảy
    this.dom.progressSlider.addEventListener("input", (e) => {
      if (!this.book) return;
      this.isSeeking = true;
      this.dom.progressPercent.textContent = `${Math.round(parseFloat(e.target.value))}%`;
    });
    this.dom.progressSlider.addEventListener("change", (e) => {
      this.isSeeking = false;
      if (!this.book || !this.book.chapters) return;
      const { chapter, within } = percentToPosition(parseFloat(e.target.value), this.book.chapters.length);
      this.goToChapter(chapter, { within });
    });

    // Kéo đi rồi trả về chỗ cũ thì không có sự kiện change
    ["pointerup", "pointercancel", "blur"].forEach(type => {
      this.dom.progressSlider.addEventListener(type, () => setTimeout(() => {
        if (!this.isSeeking) return;
        this.isSeeking = false;
        this.updateProgressSlider();
      }, 0));
    });

    // Mở Kệ Sách & Lịch Sử (Library)
    if (this.dom.btnOpenLibrary) {
      this.dom.btnOpenLibrary.addEventListener("click", () => this.openLibrary());
    }
    if (this.dom.btnCloseLibrary) {
      this.dom.btnCloseLibrary.addEventListener("click", () => this.closeAllDrawers());
    }

    // Nút upload từ header của Kệ Sách
    if (this.dom.btnLibraryUploadTrigger) {
      this.dom.btnLibraryUploadTrigger.addEventListener("click", () => this.dom.fileInput.click());
    }

    // Xóa toàn bộ lịch sử đọc
    if (this.dom.btnClearHistory) {
      this.dom.btnClearHistory.addEventListener("click", async () => {
        if (confirm("Bạn có chắc chắn muốn xóa toàn bộ lịch sử đọc sách không?")) {
          await this.storage.clearHistory();
          this.readingHistory = [];
          this.renderLibrary();
          this.showToast("Đã xóa sạch lịch sử đọc");
        }
      });
    }

    // Tìm kiếm trong Kệ Sách
    if (this.dom.librarySearchInput) {
      this.dom.librarySearchInput.addEventListener("input", (e) => {
        this.librarySearchQuery = e.target.value;
        this.renderLibrary();
      });
    }

    // Bộ lọc danh mục trong Kệ Sách (Tất cả, Lịch sử, Đang đọc dở, Đã xong)
    document.querySelectorAll(".filter-chip-btn").forEach(btn => {
      btn.addEventListener("click", () => {
        document.querySelectorAll(".filter-chip-btn").forEach(b => b.classList.remove("active"));
        btn.classList.add("active");
        this.currentLibraryFilter = btn.getAttribute("data-filter");
        this.renderLibrary();
      });
    });

    // Mở Drawer TOC
    document.getElementById("btn-open-toc").addEventListener("click", () => this.openDrawer(this.dom.drawerToc));
    document.getElementById("btn-close-toc").addEventListener("click", () => this.closeAllDrawers());

    // Mở Drawer Cài Đặt
    document.getElementById("btn-open-settings").addEventListener("click", () => this.openDrawer(this.dom.drawerSettings));
    document.getElementById("btn-close-settings").addEventListener("click", () => this.closeAllDrawers());

    // Mở Modal Upload
    document.getElementById("btn-open-upload").addEventListener("click", () => this.openDrawer(this.dom.modalUpload));
    document.getElementById("btn-close-upload").addEventListener("click", () => this.closeAllDrawers());

    // Mở Modal Bookmarks
    document.getElementById("btn-open-bookmarks").addEventListener("click", () => this.openDrawer(this.dom.modalBookmarks));
    document.getElementById("btn-close-bookmarks").addEventListener("click", () => this.closeAllDrawers());
    document.getElementById("btn-add-bookmark").addEventListener("click", () => this.addBookmark());

    // Click ra Backdrop đóng mọi panel
    this.dom.backdrop.addEventListener("click", () => this.closeAllDrawers());

    // TTS AUDIO EVENTS
    document.getElementById("btn-open-tts").addEventListener("click", () => {
      if (this.tts.isPlaying) {
        this.toggleTtsPlayPause();
      } else {
        // Tự động tìm đoạn văn đang hiển thị đầu tiên trên màn hình đọc truyện
        const startIdx = this.getFirstVisibleChunkIndex();
        this.startTts(startIdx, false);
      }
    });

    // Voice Reader Bar Controls (Đọc trực tiếp tại màn hình truyện)
    if (this.dom.ttsBarSkipPrev) {
      this.dom.ttsBarSkipPrev.addEventListener("click", () => {
        this.playTtsChunk(this.tts.currentChunkIndex - 1);
      });
    }
    if (this.dom.ttsMiniPlayBtn) {
      this.dom.ttsMiniPlayBtn.addEventListener("click", () => this.toggleTtsPlayPause());
    }
    if (this.dom.ttsBarSkipNext) {
      this.dom.ttsBarSkipNext.addEventListener("click", () => {
        this.playTtsChunk(this.tts.currentChunkIndex + 1);
      });
    }
    if (this.dom.ttsMiniInfoExpand) {
      this.dom.ttsMiniInfoExpand.addEventListener("click", () => {
        // Cuộn trang sách đến đoạn văn đang đọc
        const curChunk = this.tts.chunks[this.tts.currentChunkIndex];
        if (curChunk && curChunk.element) {
          this.followTtsChunk(curChunk);
        }
      });
    }
    if (this.dom.ttsBarVoiceSelect) {
      this.dom.ttsBarVoiceSelect.addEventListener("change", (e) => {
        this.handleVoiceChange(e.target.value);
      });
    }
    if (this.dom.ttsBarSpeedSelect) {
      this.dom.ttsBarSpeedSelect.addEventListener("change", (e) => {
        this.handleSpeedChange(parseFloat(e.target.value));
      });
    }
    if (this.dom.btnBarOpenCatalog) {
      this.dom.btnBarOpenCatalog.addEventListener("click", () => {
        this.openVoiceCatalogModal();
      });
    }
    if (this.dom.ttsMiniExpandBtn) {
      this.dom.ttsMiniExpandBtn.addEventListener("click", () => this.openFullTtsPlayer());
    }
    if (this.dom.ttsMiniCloseBtn) {
      this.dom.ttsMiniCloseBtn.addEventListener("click", () => this.stopTts());
    }

    // Khởi tạo kéo thả tự do cho Floating Widget
    this.initTtsFloatingDraggable();

    // Full Player Modal Controls
    if (this.dom.ttsFullMinimizeBtn) {
      this.dom.ttsFullMinimizeBtn.addEventListener("click", () => this.closeFullTtsPlayer());
    }
    if (this.dom.ttsFullPlayBtn) {
      this.dom.ttsFullPlayBtn.addEventListener("click", () => this.toggleTtsPlayPause());
    }
    if (this.dom.ttsFullSkipPrev) {
      this.dom.ttsFullSkipPrev.addEventListener("click", () => {
        this.playTtsChunk(this.tts.currentChunkIndex - 1);
      });
    }
    if (this.dom.ttsFullSkipNext) {
      this.dom.ttsFullSkipNext.addEventListener("click", () => {
        this.playTtsChunk(this.tts.currentChunkIndex + 1);
      });
    }

    if (this.dom.ttsFullSeekSlider) {
      this.dom.ttsFullSeekSlider.addEventListener("input", (e) => {
        const val = parseInt(e.target.value, 10);
        const total = this.tts.chunks.length;
        if (total > 0) {
          const targetIdx = Math.min(total - 1, Math.floor((val / 100) * total));
          this.playTtsChunk(targetIdx);
        }
      });
    }

    if (this.dom.ttsFullSpeedSelect) {
      this.dom.ttsFullSpeedSelect.addEventListener("change", (e) => {
        this.handleSpeedChange(parseFloat(e.target.value));
      });
    }

    if (this.dom.ttsFullVoiceSelect) {
      this.dom.ttsFullVoiceSelect.addEventListener("change", (e) => {
        this.handleVoiceChange(e.target.value);
      });
    }

    // Modal Kho Giọng Đọc AI Triggers
    if (this.dom.btnOpenVoiceCatalog) {
      this.dom.btnOpenVoiceCatalog.addEventListener("click", () => {
        this.openVoiceCatalogModal();
      });
    }

    if (this.dom.btnCloseVoiceCatalog) {
      this.dom.btnCloseVoiceCatalog.addEventListener("click", () => {
        this.closeVoiceCatalogModal();
      });
    }

    // Bộ lọc danh mục giọng đọc
    const voiceFilterBtns = document.querySelectorAll(".voice-filter-btn");
    voiceFilterBtns.forEach(btn => {
      btn.addEventListener("click", () => {
        voiceFilterBtns.forEach(b => b.classList.remove("active"));
        btn.classList.add("active");
        const filter = btn.getAttribute("data-filter") || "all";
        this.renderVoiceCatalogCards(filter);
      });
    });

    if (this.dom.ttsFullTimerSelect) {
      this.dom.ttsFullTimerSelect.addEventListener("change", (e) => {
        this.setTtsSleepTimer(e.target.value);
      });
    }

    // Keyboard Shortcuts
    window.addEventListener("keydown", (e) => this.handleKeydown(e));

    // Theme selector buttons
    document.querySelectorAll(".theme-pill-btn").forEach(btn => {
      btn.addEventListener("click", () => {
        this.settings.themeMode = btn.getAttribute("data-theme-val");
        this.saveSettings();
        this.applySettings();
      });
    });

    // Font family chips
    document.querySelectorAll(".chip-font-btn").forEach(btn => {
      btn.addEventListener("click", () => {
        this.settings.fontFamily = btn.getAttribute("data-font-val");
        this.saveSettings();
        this.applySettings();
      });
    });

    // Sliders
    const fsSlider = document.getElementById("slider-font-size");
    if (fsSlider) {
      fsSlider.addEventListener("input", (e) => {
        this.settings.fontSizePx = parseInt(e.target.value);
        this.saveSettings();
        this.applySettings();
      });
    }

    const lhSlider = document.getElementById("slider-line-height");
    if (lhSlider) {
      lhSlider.addEventListener("input", (e) => {
        this.settings.lineHeight = parseFloat(e.target.value);
        this.saveSettings();
        this.applySettings();
      });
    }

    const mgSlider = document.getElementById("slider-margin");
    if (mgSlider) {
      mgSlider.addEventListener("input", (e) => {
        this.settings.marginPx = parseInt(e.target.value);
        this.saveSettings();
        this.applySettings();
      });
    }

    document.querySelectorAll(".chip-align-btn").forEach(btn => {
      btn.addEventListener("click", () => {
        this.settings.textAlignment = btn.getAttribute("data-align-val");
        this.saveSettings();
        this.applySettings();
      });
    });

    document.querySelectorAll(".seg-mode-btn").forEach(btn => {
      btn.addEventListener("click", () => {
        const mode = btn.getAttribute("data-mode-val");
        if (mode === this.settings.readingMode) return;
        this.flushSave();
        const target = this.stickyTarget && this.stickyTarget.atEnd ? { atEnd: true } : { offset: this.anchor.offset };
        const wasRendered = this.book && this.renderedBook === this.book;
        this.renderedBook = null;
        this.settings.readingMode = mode;
        this.saveSettings();
        this.applySettings();
        if (wasRendered) {
          this.renderedBook = this.book;
          this.renderChapter(this.currentChapterIndex, target);
        }
      });
    });

    // File Input & Drag and Drop EPUB
    [this.dom.dropZone, this.dom.welcomeDropzone].filter(Boolean).forEach(zone => {
      zone.addEventListener("click", () => this.dom.fileInput.click());
      zone.addEventListener("keydown", (e) => {
        if (e.key !== "Enter" && e.key !== " ") return;
        e.preventDefault();
        this.dom.fileInput.click();
      });
    });
    this.dom.fileInput.addEventListener("change", (e) => {
      if (e.target.files && e.target.files[0]) {
        this.handleFile(e.target.files[0]);
      }
    });

    window.addEventListener("dragover", (e) => e.preventDefault());
    window.addEventListener("drop", (e) => {
      e.preventDefault();
      if (e.dataTransfer.files && e.dataTransfer.files[0]) {
        this.handleFile(e.dataTransfer.files[0]);
      }
    });

    // Window Resize
    window.addEventListener("resize", () => this.relayout());
  }

  /**
   * Xử lý bấm trên vùng đọc. Chế độ lật trang: 25% trái lùi, 25% phải tiến, giữa ẩn/hiện thanh;
   * chế độ cuộn: ẩn/hiện thanh. Bỏ qua khi đang chọn chữ hoặc bấm vào phần tử tương tác.
   *
   * @param {MouseEvent} e Sự kiện click.
   */
  handleStageClick(e) {
    if (!this.book) return;
    const selecting = String(window.getSelection() || "").length > 0;
    const link = e.target.closest("a[href], a[data-epub-href]");
    if (link) {
      const href = link.getAttribute("data-epub-href");
      if (href !== null) {
        e.preventDefault();
        if (!selecting) this.followLink(href);
      }
      return;
    }
    if (selecting || e.target.closest("button, input, select, textarea, summary, .welcome-reader-screen")) return;

    if (this.settings.readingMode === "paged") {
      const rect = this.dom.stage.getBoundingClientRect();
      const ratio = (e.clientX - rect.left) / rect.width;
      if (ratio < 0.25) return this.prevPage();
      if (ratio > 0.75) return this.nextPage();
    }
    this.toggleControls();
  }

  /**
   * Xử lý phím tắt. Không chiếm tổ hợp của trình duyệt, không giành phím của phần tử đang focus,
   * không lật trang khi có ngăn kéo/hộp thoại đang mở.
   *
   * @param {KeyboardEvent} e Sự kiện bàn phím.
   */
  handleKeydown(e) {
    if (e.ctrlKey || e.metaKey || e.altKey) return;
    const target = e.target;
    if (["INPUT", "TEXTAREA", "SELECT"].includes(target.tagName) || target.isContentEditable) return;

    const fullPlayer = this.tts.isFullPlayerOpen;
    if (fullPlayer && e.key === " " && !this.dom.ttsFullPlayer.contains(target)) {
      // Focus còn nằm ở nút phía sau trình phát: Space vẫn chỉ phát/dừng
      e.preventDefault();
      this.toggleTtsPlayPause();
      return;
    }
    if ((e.key === " " || e.key === "Enter") && target.closest && target.closest("button, a, select, [role=button]")) return;

    const overlayOpen = fullPlayer || this.dom.backdrop.classList.contains("active");

    switch (e.key) {
      case "ArrowRight":
      case "PageDown":
        if (overlayOpen) return;
        e.preventDefault();
        this.nextPage();
        break;
      case "ArrowLeft":
      case "PageUp":
        if (overlayOpen) return;
        e.preventDefault();
        this.prevPage();
        break;
      case " ":
        if (fullPlayer || (!overlayOpen && this.tts.isPlaying)) {
          e.preventDefault();
          this.toggleTtsPlayPause();
        } else if (!overlayOpen) {
          e.preventDefault();
          this.nextPage();
        }
        break;
      case "f":
      case "F":
        if (!document.fullscreenElement) {
          document.documentElement.requestFullscreen().catch(() => {});
        } else {
          document.exitFullscreen().catch(() => {});
        }
        break;
      case "t":
      case "T": {
        const themes = ["light", "sepia", "paper", "dark", "midnight"];
        const curIdx = themes.indexOf(this.settings.themeMode);
        this.settings.themeMode = themes[(curIdx + 1) % themes.length];
        this.saveSettings();
        this.applySettings();
        this.showToast(`Giao diện: ${this.settings.themeMode.toUpperCase()}`);
        break;
      }
      case "l":
      case "L":
        if (this.dom.modalLibrary.classList.contains("active")) {
          this.closeAllDrawers();
        } else {
          this.openLibrary();
        }
        break;
      case "m":
      case "M":
        this.openDrawer(this.dom.drawerToc);
        break;
      case "Escape":
        this.closeAllDrawers();
        break;
    }
  }
}

// Khởi chạy khi tài liệu tải xong
document.addEventListener("DOMContentLoaded", () => {
  window.epubProReader = new EpubProReader();
});
