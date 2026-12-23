/**
 * Trình phân tích tệp EPUB chạy hoàn toàn phía Client (Trình duyệt)
 * Sử dụng thư viện JSZip để giải nén và phân tích cấu trúc OPF / Spine / TOC
 */

/** Thẻ nguy hiểm: xóa hẳn cùng toàn bộ nội dung bên trong. */
const EPUB_DROP_TAGS = new Set([
  "script", "style", "iframe", "frame", "frameset", "object", "embed", "applet", "link", "meta", "base",
  "title", "head", "form", "input", "button", "textarea", "select", "option", "template", "noscript",
  "annotation", "annotation-xml", "animate", "animatemotion", "animatetransform", "set", "foreignobject", "use"
]);

/** Thẻ được giữ lại; thẻ không nằm trong danh sách này sẽ bị gỡ vỏ và giữ con. */
const EPUB_KEEP_TAGS = new Set([
  "p", "div", "span", "h1", "h2", "h3", "h4", "h5", "h6", "a", "img", "figure", "figcaption",
  "ul", "ol", "li", "dl", "dt", "dd", "blockquote", "pre", "code", "em", "strong", "b", "i", "u", "s",
  "strike", "del", "ins", "sub", "sup", "small", "big", "br", "hr", "section", "article", "aside",
  "header", "footer", "nav", "main", "table", "thead", "tbody", "tfoot", "tr", "td", "th", "caption",
  "colgroup", "col", "ruby", "rt", "rp", "rb", "rtc", "cite", "q", "abbr", "acronym", "dfn", "kbd",
  "samp", "var", "mark", "time", "address", "center", "wbr", "bdi", "bdo", "tt", "details", "summary"
]);

/** Thẻ hình vẽ SVG cơ bản (sơ đồ, hình minh họa). */
const EPUB_SVG_TAGS = new Set([
  "svg", "image", "g", "path", "rect", "circle", "ellipse", "line", "polyline", "polygon", "text", "tspan"
]);

/** Thuộc tính trình bày của hình SVG, đọc cả từ style; giá trị chứa url() bị bỏ. */
const EPUB_SVG_PAINT = [
  "fill", "stroke", "stroke-width", "stroke-dasharray", "stroke-linecap", "stroke-linejoin", "opacity",
  "fill-opacity", "stroke-opacity", "fill-rule", "font-size", "text-anchor"
];
const EPUB_SVG_ATTRS = EPUB_SVG_PAINT.concat([
  "d", "x", "y", "dx", "dy", "x1", "y1", "x2", "y2", "cx", "cy", "r", "rx", "ry", "points", "transform"
]);

/** Thẻ trình bày công thức MathML. */
const EPUB_MATH_TAGS = new Set([
  "math", "mrow", "mi", "mo", "mn", "ms", "mtext", "mspace", "msqrt", "mroot", "mfrac", "msub", "msup",
  "msubsup", "munder", "mover", "munderover", "mtable", "mtr", "mtd", "mstyle", "mpadded", "mphantom",
  "mmultiscripts", "mprescripts", "menclose"
]);
const EPUB_MATH_ATTRS = ["display", "displaystyle", "mathvariant", "stretchy", "fence", "accent", "linethickness"];

/** Thuộc tính được phép theo từng thẻ (ngoài các thuộc tính chung). */
const EPUB_TAG_ATTRS = {
  img: ["alt", "width", "height"],
  td: ["colspan", "rowspan"],
  th: ["colspan", "rowspan", "scope"],
  col: ["span"],
  colgroup: ["span"],
  ol: ["start", "type", "reversed"],
  li: ["value"],
  time: ["datetime"],
  svg: ["viewbox", "width", "height", "preserveaspectratio"],
  image: ["x", "y", "width", "height", "preserveaspectratio"]
};

const EPUB_GLOBAL_ATTRS = ["lang", "title", "dir", "data-epub-id", "data-epub-href", "data-epub-src", "data-epub-broken"];

const EPUB_STYLE_PROPS = ["text-align", "font-style", "font-weight", "text-decoration", "text-indent", "vertical-align"];

/**
 * Giải mã đường dẫn dạng URL mà không ném lỗi khi chuỗi chứa ký tự % sai định dạng.
 *
 * @param {string} value Chuỗi cần giải mã.
 * @returns {string} Chuỗi đã giải mã, hoặc nguyên văn nếu không giải mã được.
 */
function safeDecodeEpubPath(value) {
  try {
    return decodeURIComponent(value);
  } catch (e) {
    return value;
  }
}

/**
 * Ghép đường dẫn tương đối trong file zip và chuẩn hóa các đoạn "." / "..".
 *
 * @param {string} base Thư mục gốc (kết thúc bằng "/" hoặc rỗng).
 * @param {string} relative Đường dẫn tương đối, bắt đầu bằng "/" nghĩa là tính từ gốc zip.
 * @returns {string} Đường dẫn đầy đủ đã chuẩn hóa.
 */
function resolveEpubPath(base, relative) {
  const stack = relative.startsWith("/") || !base ? [] : base.split("/").filter(Boolean);
  for (const part of relative.split("/")) {
    if (part === "" || part === ".") continue;
    if (part === "..") {
      if (stack.length > 0) stack.pop();
    } else {
      stack.push(part);
    }
  }
  return stack.join("/");
}

/**
 * Chuyển liên kết trong sách thành thuộc tính an toàn trên thẻ đích.
 *
 * @param {Element} source Thẻ <a> gốc.
 * @param {Element} target Thẻ <a> đã làm sạch.
 * @param {string} chapterPath Đường dẫn của chương chứa liên kết (rỗng với sách lưu từ bản cũ).
 */
function sanitizeEpubLink(source, target, chapterPath) {
  if (source.hasAttribute("data-epub-href")) return;
  const href = (source.getAttribute("href") || source.getAttribute("xlink:href") || "").trim();
  if (!href) return;

  if (/^(https?:|mailto:)/i.test(href)) {
    target.setAttribute("href", href);
    target.setAttribute("target", "_blank");
    target.setAttribute("rel", "noopener noreferrer");
    return;
  }
  if (/^[a-z][a-z0-9+.-]*:/i.test(href) || href.startsWith("//") || !chapterPath) return;

  const hashAt = href.indexOf("#");
  const fragment = hashAt >= 0 ? href.slice(hashAt) : "";
  const file = (hashAt >= 0 ? href.slice(0, hashAt) : href).split("?")[0];
  const chapterDir = chapterPath.slice(0, chapterPath.lastIndexOf("/") + 1);
  const path = file ? resolveEpubPath(chapterDir, file) : chapterPath;
  target.setAttribute("data-epub-href", path + fragment);
}

/**
 * Chỉ giữ nguồn ảnh an toàn: data:image (trừ SVG) và http(s); ảnh blob: cũ được đánh dấu hỏng.
 *
 * @param {Element} source Thẻ ảnh gốc (img hoặc svg image).
 * @param {Element} target Thẻ ảnh đã làm sạch.
 */
function sanitizeEpubImageSource(source, target) {
  if (source.hasAttribute("data-epub-src")) return;
  const isSvg = target.localName === "image";
  const src = (isSvg
    ? source.getAttribute("href") || source.getAttribute("xlink:href")
    : source.getAttribute("src")) || "";

  if (/^blob:/i.test(src)) {
    target.setAttribute("data-epub-broken", "1");
  } else if (/^https?:/i.test(src) || (/^data:image\//i.test(src) && !/^data:image\/svg/i.test(src))) {
    target.setAttribute(isSvg ? "href" : "src", src);
  }
}

/**
 * Sao chép các nút con đã làm sạch từ cây nguồn sang cây đích theo danh sách cho phép.
 *
 * @param {Node} source Nút nguồn.
 * @param {Node} target Nút đích.
 * @param {Document} doc Tài liệu trơ (không chạy script, không tải tài nguyên) để tạo nút.
 * @param {string} chapterPath Đường dẫn chương, dùng để phân giải liên kết nội bộ.
 */
function appendSanitizedChildren(source, target, doc, chapterPath) {
  for (const node of source.childNodes) {
    if (node.nodeType === 3) {
      target.appendChild(doc.createTextNode(node.nodeValue));
      continue;
    }
    if (node.nodeType !== 1) continue;

    const tag = node.localName.toLowerCase();
    if (EPUB_DROP_TAGS.has(tag)) continue;

    const isSvg = node.namespaceURI === "http://www.w3.org/2000/svg";
    const isMath = node.namespaceURI === "http://www.w3.org/1998/Math/MathML";
    const keep = (isSvg ? EPUB_SVG_TAGS : isMath ? EPUB_MATH_TAGS : EPUB_KEEP_TAGS).has(tag);
    // Bỏ cả mô tả của SVG để không lộ thành chữ trong chương
    if (isSvg && tag === "desc") continue;
    if (!keep) {
      appendSanitizedChildren(node, target, doc, chapterPath);
      continue;
    }

    const el = isSvg || isMath ? doc.createElementNS(node.namespaceURI, tag) : doc.createElement(tag);

    const allowed = EPUB_GLOBAL_ATTRS.concat(
      EPUB_TAG_ATTRS[tag] || [], isSvg ? EPUB_SVG_ATTRS : [], isMath ? EPUB_MATH_ATTRS : []);
    for (const attr of node.attributes) {
      if (allowed.includes(attr.name.toLowerCase()) && !(isSvg && /url\s*\(|\\/i.test(attr.value))) {
        el.setAttribute(attr.name, attr.value);
      }
    }

    // id/name của sách được đổi sang data-epub-id để không đè CSS và getElementById của ứng dụng
    const anchorId = node.getAttribute("id") || (tag === "a" ? node.getAttribute("name") : null);
    if (anchorId) el.setAttribute("data-epub-id", anchorId);

    if (node.style && el.style) {
      for (const prop of EPUB_STYLE_PROPS) {
        const value = node.style.getPropertyValue(prop);
        if (value) el.style.setProperty(prop, value);
      }
    }

    if (isSvg && node.style) {
      for (const prop of EPUB_SVG_PAINT) {
        const value = node.style.getPropertyValue(prop);
        if (value && !/url\s*\(|\\/i.test(value)) el.setAttribute(prop, value);
      }
    }

    if (tag === "a") sanitizeEpubLink(node, el, chapterPath);
    if (tag === "img" || (isSvg && tag === "image")) sanitizeEpubImageSource(node, el);

    appendSanitizedChildren(node, el, doc, chapterPath);
    target.appendChild(el);
  }
}

/**
 * Làm sạch HTML nội dung chương theo danh sách cho phép. Gọi lại nhiều lần cho cùng kết quả.
 * Dùng cả khi nhập sách và khi hiển thị (sách lưu từ bản cũ chưa được làm sạch).
 *
 * @param {string} html HTML phần thân chương.
 * @param {string} [chapterPath] Đường dẫn chương trong file EPUB.
 * @returns {DocumentFragment} Cây nút an toàn, thuộc một tài liệu trơ.
 */
function sanitizeEpubFragment(html, chapterPath = "") {
  const doc = new DOMParser().parseFromString(String(html || ""), "text/html");
  const fragment = doc.createDocumentFragment();
  appendSanitizedChildren(doc.body, fragment, doc, chapterPath || "");
  return fragment;
}

class EpubParser {
  constructor() {
    this.zip = null;
    this.opfPath = "";
    this.baseDir = "";
    this.manifest = new Map();
    this.spine = [];
    this.toc = [];
    this.metadata = {};
    this.resources = {};
    this.missingChapters = 0;
  }

  /**
   * Phân tích tệp EPUB từ File (Drag & Drop hoặc Input) hoặc ArrayBuffer
   * @param {File|Blob|ArrayBuffer} data
   * @returns {Promise<Object>} Cấu trúc sách đã chuẩn hóa, kèm `resources` (đường dẫn zip -> Blob ảnh)
   *          và `missingChapters` (số chương trong spine không tìm thấy).
   * @throws {Error} Khi thiếu JSZip, container.xml, rootfile hoặc file OPF.
   */
  async parse(data) {
    if (typeof JSZip === "undefined") {
      throw new Error("Thư viện JSZip chưa được tải. Vui lòng kiểm tra tệp js/vendor/jszip.min.js.");
    }

    this.manifest.clear();
    this.spine = [];
    this.toc = [];
    this.metadata = {};
    this.resources = {};
    this.missingChapters = 0;

    this.zip = await JSZip.loadAsync(data);

    // 1. Tìm container.xml
    const containerEntry = this.zip.file("META-INF/container.xml");
    if (!containerEntry) {
      throw new Error("Không tìm thấy META-INF/container.xml hợp lệ trong tệp EPUB");
    }

    const containerXmlText = await containerEntry.async("text");
    const parser = new DOMParser();
    const containerDoc = parser.parseFromString(containerXmlText, "application/xml");
    const rootfileEl = containerDoc.querySelector("rootfile");
    if (!rootfileEl) {
      throw new Error("Không tìm thấy thẻ rootfile trong container.xml");
    }

    const rootPath = rootfileEl.getAttribute("full-path");
    this.opfPath = this._findZipPath("", rootPath) || rootPath;
    const lastSlash = this.opfPath.lastIndexOf("/");
    this.baseDir = lastSlash !== -1 ? this.opfPath.substring(0, lastSlash + 1) : "";

    // 2. Đọc file OPF
    const opfEntry = this.zip.file(this.opfPath);
    if (!opfEntry) {
      throw new Error(`Không tìm thấy file OPF tại đường dẫn: ${this.opfPath}`);
    }

    const opfXmlText = await opfEntry.async("text");
    const opfDoc = parser.parseFromString(opfXmlText, "application/xml");

    // Metadata
    this.metadata = this._parseMetadata(opfDoc);

    // Manifest
    this._parseManifest(opfDoc);

    // Spine
    this._parseSpine(opfDoc);

    // TOC
    await this._parseToc(opfDoc);

    // 3. Đọc và chuẩn hóa nội dung các chương theo thứ tự spine
    const chapters = await this._loadChapters();
    const cover = await this._loadCover();

    return {
      title: this.metadata.title || "Tác phẩm chưa đặt tên",
      author: this.metadata.creator || "Tác giả khuyết danh",
      publisher: this.metadata.publisher || "EpubPro Web Reader",
      description: this.metadata.description || "",
      cover: cover,
      chapters: chapters,
      resources: this.resources,
      missingChapters: this.missingChapters
    };
  }

  _parseMetadata(opfDoc) {
    const meta = {};
    const titleEl = opfDoc.querySelector("title, dc\\:title");
    meta.title = titleEl ? titleEl.textContent.trim() : "Chưa có tiêu đề";

    const creatorEl = opfDoc.querySelector("creator, dc\\:creator");
    meta.creator = creatorEl ? creatorEl.textContent.trim() : "Khuyết danh";

    const publisherEl = opfDoc.querySelector("publisher, dc\\:publisher");
    meta.publisher = publisherEl ? publisherEl.textContent.trim() : "";

    const descEl = opfDoc.querySelector("description, dc\\:description");
    meta.description = descEl ? descEl.textContent.trim() : "";

    return meta;
  }

  /**
   * Đọc manifest, phân giải đường dẫn theo thư mục của OPF.
   *
   * @param {Document} opfDoc Tài liệu OPF.
   */
  _parseManifest(opfDoc) {
    const items = opfDoc.querySelectorAll("manifest > item");
    for (const item of items) {
      const id = item.getAttribute("id");
      const href = item.getAttribute("href") || "";
      const mediaType = item.getAttribute("media-type") || "";
      const properties = item.getAttribute("properties") || "";

      // Giải quyết đường dẫn tương đối so với baseDir của file OPF
      const fullPath = this._findZipPath(this.baseDir, href) || resolveEpubPath(this.baseDir, href);

      this.manifest.set(id, {
        id,
        href,
        fullPath,
        mediaType,
        properties
      });
    }
  }

  /**
   * Đọc thứ tự chương; idref không có trong manifest được tính là chương thiếu.
   *
   * @param {Document} opfDoc Tài liệu OPF.
   */
  _parseSpine(opfDoc) {
    const itemrefs = opfDoc.querySelectorAll("spine > itemref");
    for (const itemref of itemrefs) {
      const idref = itemref.getAttribute("idref");
      if (this.manifest.has(idref)) {
        this.spine.push(this.manifest.get(idref));
      } else {
        this.missingChapters++;
      }
    }
  }

  /**
   * Thêm một mục lục, đường dẫn được chuẩn hóa tương đối theo file nav/ncx.
   *
   * @param {string} title Tiêu đề mục.
   * @param {string} href Đường dẫn gốc ghi trong nav/ncx.
   * @param {string} tocPath Đường dẫn đầy đủ của file nav/ncx.
   */
  _addTocEntry(title, href, tocPath) {
    const file = href.split("#")[0].split("?")[0];
    if (!title || !file) return;
    const dir = tocPath.substring(0, tocPath.lastIndexOf("/") + 1);
    this.toc.push({ title, path: this._findZipPath(dir, href) || resolveEpubPath(dir, file) });
  }

  /**
   * Đọc mục lục từ nav (EPUB3), dự phòng NCX (EPUB2).
   *
   * @param {Document} opfDoc Tài liệu OPF.
   */
  async _parseToc(opfDoc) {
    // Thử tìm EPUB3 nav doc trước
    let navItem = null;
    for (const item of this.manifest.values()) {
      if (item.properties.includes("nav")) {
        navItem = item;
        break;
      }
    }

    if (navItem) {
      try {
        const file = this.zip.file(navItem.fullPath);
        if (file) {
          const text = await file.async("text");
          const parser = new DOMParser();
          const doc = parser.parseFromString(text, "text/html");
          const links = doc.querySelectorAll("nav[epub\\:type='toc'] a, nav a");
          for (const a of links) {
            this._addTocEntry(a.textContent.trim(), a.getAttribute("href") || "", navItem.fullPath);
          }
        }
      } catch (e) {
        console.warn("Không parse được nav doc:", e);
      }
    }

    // Nếu chưa có, thử tìm EPUB2 toc.ncx
    if (this.toc.length === 0) {
      let ncxItem = null;
      for (const item of this.manifest.values()) {
        if (item.mediaType === "application/x-dtbncx+xml" || item.id === "ncx" || item.href.endsWith(".ncx")) {
          ncxItem = item;
          break;
        }
      }

      if (ncxItem) {
        try {
          const file = this.zip.file(ncxItem.fullPath);
          if (file) {
            const text = await file.async("text");
            const parser = new DOMParser();
            const doc = parser.parseFromString(text, "application/xml");
            const navPoints = doc.querySelectorAll("navPoint");
            for (const np of navPoints) {
              const textEl = np.querySelector("text");
              const contentEl = np.querySelector("content");
              if (textEl && contentEl) {
                this._addTocEntry(textEl.textContent.trim(), contentEl.getAttribute("src") || "", ncxItem.fullPath);
              }
            }
          }
        } catch (e) {
          console.warn("Không parse được NCX TOC:", e);
        }
      }
    }
  }

  /**
   * Lưu ảnh từ zip vào `resources` (mỗi đường dẫn chỉ lưu một lần) với MIME đúng.
   *
   * @param {string} path Đường dẫn đầy đủ trong zip.
   * @returns {Promise<boolean>} true nếu ảnh đã có trong resources.
   */
  async _addResource(path) {
    if (Object.prototype.hasOwnProperty.call(this.resources, path)) return true;
    const zipFile = this.zip.file(path);
    if (!zipFile || path === "__proto__") return false;
    try {
      const bytes = await zipFile.async("uint8array");
      this.resources[path] = new Blob([bytes], { type: this._mimeFor(path) });
      return true;
    } catch (e) {
      console.warn("Lỗi trích xuất ảnh:", path, e);
      return false;
    }
  }

  /**
   * Xác định MIME của tài nguyên theo manifest, dự phòng theo phần mở rộng.
   *
   * @param {string} path Đường dẫn đầy đủ trong zip.
   * @returns {string} Kiểu MIME.
   */
  _mimeFor(path) {
    for (const item of this.manifest.values()) {
      if (item.fullPath === path && item.mediaType.startsWith("image/")) return item.mediaType;
    }
    const types = {
      jpg: "image/jpeg", jpeg: "image/jpeg", png: "image/png", gif: "image/gif",
      webp: "image/webp", svg: "image/svg+xml", bmp: "image/bmp", avif: "image/avif"
    };
    return types[path.split(".").pop().toLowerCase()] || "application/octet-stream";
  }

  /**
   * Lưu ảnh bìa vào resources.
   *
   * @returns {Promise<string|null>} Đường dẫn ảnh bìa trong zip, hoặc null.
   */
  async _loadCover() {
    // Tìm cover trong manifest properties
    for (const item of this.manifest.values()) {
      if (item.properties.includes("cover-image") || (item.id || "").toLowerCase().includes("cover")) {
        if (item.mediaType.startsWith("image/") && await this._addResource(item.fullPath)) {
          return item.fullPath;
        }
      }
    }
    return null;
  }

  /**
   * Đọc các chương theo spine, làm sạch nội dung và tách ảnh sang resources.
   *
   * @returns {Promise<Array<Object>>} Danh sách {id, title, path, content}.
   */
  async _loadChapters() {
    const chapters = [];
    const parser = new DOMParser();

    for (let i = 0; i < this.spine.length; i++) {
      const item = this.spine[i];
      const file = this.zip.file(item.fullPath);
      if (!file) {
        this.missingChapters++;
        continue;
      }

      // XHTML cho phép <title/>, <a id="x"/>; bộ phân tích HTML coi đó là thẻ chưa đóng và nuốt phần sau
      const htmlText = (await file.async("text")).replace(
        /<(title|script|style|iframe|textarea|a|span|div|p|i|b|em|strong|td|th|li)(\s(?:[^<>"']|"[^"]*"|'[^']*')*)?\/>/gi,
        "<$1$2></$1>"
      );

      // Tìm tên chương từ TOC hoặc từ thẻ h1/h2/title trong chính văn bản
      let chapterTitle = this._findTocTitle(item.fullPath) || `Chương ${i + 1}`;

      const itemDir = item.fullPath.substring(0, item.fullPath.lastIndexOf("/") + 1);
      const doc = parser.parseFromString(htmlText, "text/html");

      // Lấy title nếu chưa có từ TOC
      if (chapterTitle.startsWith("Chương ")) {
        const headerEl = doc.querySelector("h1, h2, h3, title");
        if (headerEl && headerEl.textContent.trim().length > 0) {
          chapterTitle = headerEl.textContent.trim();
        }
      }

      // Xử lý các thẻ ảnh (img, svg image, picture)
      await this._resolveEmbeddedImages(doc, itemDir);

      const holder = document.implementation.createHTMLDocument("").createElement("div");
      holder.appendChild(holder.ownerDocument.importNode(
        sanitizeEpubFragment(doc.body ? doc.body.innerHTML : "", item.fullPath), true));

      chapters.push({
        id: item.id || `chapter-${i}`,
        title: chapterTitle,
        path: item.fullPath,
        content: holder.innerHTML
      });
    }

    return chapters;
  }

  /**
   * Tìm tiêu đề mục lục theo đường dẫn đầy đủ; chỉ dùng tên file khi tên đó là duy nhất.
   *
   * @param {string} path Đường dẫn đầy đủ của chương.
   * @returns {string|null} Tiêu đề, hoặc null nếu không khớp.
   */
  _findTocTitle(path) {
    const exact = this.toc.find(item => item.path === path);
    if (exact) return exact.title;

    const baseName = value => value.split("/").pop();
    const sameName = this.toc.filter(item => baseName(item.path) === baseName(path));
    if (sameName.length > 0 && new Set(sameName.map(item => item.path)).size === 1) {
      return sameName[0].title;
    }
    return null;
  }

  /**
   * Thay đường dẫn ảnh nội bộ bằng `data-epub-src` và lưu ảnh vào resources.
   *
   * @param {Document} doc Tài liệu chương.
   * @param {string} itemDir Thư mục của file chương trong zip.
   */
  async _resolveEmbeddedImages(doc, itemDir) {
    const imgElements = doc.querySelectorAll("img, image");
    for (const img of imgElements) {
      img.removeAttribute("data-epub-src");
      const isSvg = img.localName.toLowerCase() === "image";
      const src = isSvg
        ? img.getAttribute("xlink:href") || img.getAttribute("href")
        : img.getAttribute("src");
      if (!src || /^[a-z][a-z0-9+.-]*:/i.test(src) || src.startsWith("//")) continue;

      const imagePath = this._findZipPath(itemDir, src);
      if (imagePath && await this._addResource(imagePath)) {
        img.setAttribute("data-epub-src", imagePath);
        img.removeAttribute(isSvg ? "xlink:href" : "src");
        if (isSvg) img.removeAttribute("href");
      }
    }
  }

  /**
   * Tìm đường dẫn có thật trong zip: thử nguyên văn rồi bản đã giải mã URL, bỏ phần # và ?.
   *
   * @param {string} base Thư mục gốc để ghép.
   * @param {string} href Đường dẫn ghi trong tài liệu.
   * @returns {string|null} Đường dẫn trong zip, hoặc null nếu không có.
   */
  _findZipPath(base, href) {
    if (!href) return null;
    const clean = href.split("#")[0].split("?")[0];
    if (!clean) return null;
    for (const candidate of [clean, safeDecodeEpubPath(clean)]) {
      const path = resolveEpubPath(base, candidate);
      if (this.zip.file(path)) return path;
    }
    return null;
  }
}

window.EpubParser = EpubParser;
window.sanitizeEpubFragment = sanitizeEpubFragment;
