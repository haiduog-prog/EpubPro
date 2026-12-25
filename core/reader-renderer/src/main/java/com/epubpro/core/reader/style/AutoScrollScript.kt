package com.epubpro.core.reader.style

/**
 * Phần JavaScript của tính năng tự cuộn, được [CssInjector.generateJsBridgeScript] chèn vào cùng hàm bao với phần còn
 * lại của trang nên dùng chung biến và hàm ở đó (`readVerticalScroll`, `currentPage`, `epubproGoNextPage`...).
 *
 * - Cuộn dọc: trang trôi đều theo một "dòng đang đọc" tiến với đúng tốc độ người đọc chọn.
 * - Lật ngang: mỗi trang dừng lâu hay nhanh tùy số chữ trên trang đó rồi tự lật.
 *
 * App chỉ bật, tắt và đổi tốc độ. Hết chương thì xin chương sau theo đúng đường của thao tác chạm, nên màn che và thứ
 * tự nạp chương không đổi.
 */
internal const val AUTO_SCROLL_SCRIPT = """
                // Trang phải đứng yên chừng này sau khi người đọc chạm hoặc vuốt thì mới tự cuộn tiếp.
                var AUTO_SCROLL_SETTLE_MS = 400;
                // Ngắn hơn khoảng gom của phần đồng bộ (6 giây): đang trôi thì chỉ lưu trên máy, dừng lại hoặc sang
                // chương mới gửi lên máy chủ.
                var AUTO_SCROLL_REPORT_MS = 5000;
                var AUTO_TURN_TICK_MS = 250;
                var AUTO_TURN_MIN_PAGE_MS = 4000;
                var AUTO_TURN_PICTURE_PAGE_MS = 10000;

                // Ký tự mỗi phút; 0 là đang tắt hoặc tạm dừng.
                var autoScrollSpeed = 0;
                var autoScrollLastTick = 0;
                var isAutoScrollScheduled = false;
                var isAutoScrollHeld = false;
                // Đã đọc hết chương và đã báo, chờ trang mới, để không xin chương sau nhiều lần.
                var isAutoScrollChapterDone = false;

                // Cuộn dọc: vị trí cuộn đã đặt lần cuối và dòng đang đọc, tính từ đầu chương; trang trôi nhanh bằng
                // mấy phần tốc độ của dòng đang đọc.
                var autoScrollTop = -1;
                var autoScrollEye = 0;
                var autoScrollRatio = 0;
                var autoScrollResumeAt = 0;
                var autoScrollReportedAt = 0;
                var autoScrollMeasuredHeight = 0;
                var autoScrollPixelsPerCharacter = 0;

                // Lật ngang: trang đang đếm giờ.
                var autoTurnPage = 0;
                var autoTurnElapsedMs = 0;
                var autoTurnCharacters = 0;

                function isAutoScrollBlocked() {
                    var selection = window.getSelection();
                    return isAutoScrollHeld || (!!selection && !selection.isCollapsed);
                }

                function finishAutoScrollChapter() {
                    isAutoScrollChapterDone = true;
                    if (hasNextChapter) {
                        window.epubproGoNextPage();
                    } else if (window.ReaderJsBridge && window.ReaderJsBridge.onAutoScrollFinished) {
                        window.ReaderJsBridge.onAutoScrollFinished();
                    }
                }

                // Pixel mỗi giây để hết chữ của chương đúng tốc độ đã chọn. Ảnh không có chữ nên không tính vào chiều
                // cao phần chữ; chương gần như không có chữ thì trôi đều, không vụt qua.
                function getAutoScrollPixelsPerSecond(scroll) {
                    if (autoScrollMeasuredHeight !== scroll.contentHeight) {
                        autoScrollMeasuredHeight = scroll.contentHeight;
                        var pictureHeight = 0;
                        document.querySelectorAll('img, svg').forEach(function(picture) {
                            pictureHeight += picture.getBoundingClientRect().height;
                        });
                        var characters = document.body.innerText.trim().replace(/\s+/g, ' ').length;
                        autoScrollPixelsPerCharacter =
                            characters > 0 ? (scroll.contentHeight - pictureHeight) / characters : 0;
                    }
                    if (autoScrollPixelsPerCharacter <= 0) return scroll.viewportHeight / 10;
                    return Math.min(scroll.viewportHeight / 4, autoScrollSpeed / 60 * autoScrollPixelsPerCharacter);
                }

                function stepAutoScroll(now, elapsedMs) {
                    var scroll = readVerticalScroll();
                    // Vị trí đổi không phải do tự cuộn (vuốt, đà cuộn, chạm để sang trang): đi theo vị trí mới.
                    var tolerance = now < autoScrollResumeAt ? 0.5 : 2;
                    if (Math.abs(scroll.top - autoScrollTop) > tolerance) {
                        autoScrollTop = scroll.top;
                        autoScrollEye = Math.min(scroll.top * 2, scroll.top + scroll.viewportHeight / 3);
                        autoScrollRatio = 0;
                        autoScrollResumeAt = now + AUTO_SCROLL_SETTLE_MS;
                        isAutoScrollChapterDone = false;
                    }
                    if (isAutoScrollBlocked()) autoScrollResumeAt = now + AUTO_SCROLL_SETTLE_MS;
                    if (now < autoScrollResumeAt || isAutoScrollChapterDone) return;

                    // Dòng đang đọc nằm ở một phần ba màn hình. Đầu chương nó đi từ mép trên xuống đó nên trang trôi
                    // chậm bằng một nửa. Gần cuối, trang trôi chậm lại vừa đủ để tới đáy cùng lúc với dòng cuối.
                    var maxTop = Math.max(0, scroll.contentHeight - scroll.viewportHeight);
                    var ratioToEnd = (maxTop - autoScrollTop) / Math.max(1, scroll.contentHeight - autoScrollEye);
                    var isEyeNearTop = autoScrollEye - autoScrollTop < scroll.viewportHeight / 3;
                    var ratio = ratioToEnd <= 0.5 ? ratioToEnd : (isEyeNearTop ? 0.5 : 1);
                    // Đổi tốc độ dần trong khoảng một giây để trang không giật.
                    autoScrollRatio += (ratio - autoScrollRatio) * elapsedMs / 1000;
                    var pixels = getAutoScrollPixelsPerSecond(scroll) * elapsedMs / 1000;
                    autoScrollEye += pixels;
                    autoScrollTop = Math.min(maxTop, autoScrollTop + pixels * autoScrollRatio);
                    window.scrollTo(0, autoScrollTop);
                    // Trang trôi liên tục nên lần đo chờ-cuộn-xong không bao giờ tới lượt: tự báo vị trí theo nhịp.
                    if (now - autoScrollReportedAt >= AUTO_SCROLL_REPORT_MS) {
                        autoScrollReportedAt = now;
                        updatePageMetrics();
                    }
                    if (autoScrollEye >= scroll.contentHeight) finishAutoScrollChapter();
                }

                // Số ký tự đang hiện trên trang, chia theo bề rộng chữ khi một đoạn nằm vắt qua hai trang.
                function countCharactersOnPage() {
                    var pageWidth = window.innerWidth || 1;
                    var range = document.createRange();
                    var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
                    var count = 0, node;
                    while ((node = walker.nextNode())) {
                        range.selectNodeContents(node);
                        var rects = range.getClientRects();
                        var width = 0, shownWidth = 0;
                        for (var i = 0; i < rects.length; i++) {
                            width += rects[i].width;
                            if (rects[i].left >= 0 && rects[i].left < pageWidth) shownWidth += rects[i].width;
                        }
                        if (shownWidth > 0) count += node.data.replace(/\s+/g, ' ').length * shownWidth / width;
                    }
                    return count;
                }

                function stepAutoPageTurn(elapsedMs) {
                    if (!isLayoutReady || isExecutingScroll || isDraggingPage || isCoverOverlayActive) return;
                    if (autoTurnPage !== currentPage) {
                        autoTurnPage = currentPage;
                        autoTurnElapsedMs = 0;
                        autoTurnCharacters = countCharactersOnPage();
                        isAutoScrollChapterDone = false;
                    }
                    if (isAutoScrollBlocked() || isAutoScrollChapterDone) return;
                    autoTurnElapsedMs += elapsedMs;
                    var pageMs = autoTurnCharacters > 0
                        ? Math.max(AUTO_TURN_MIN_PAGE_MS, autoTurnCharacters / autoScrollSpeed * 60000)
                        : AUTO_TURN_PICTURE_PAGE_MS;
                    if (autoTurnElapsedMs < pageMs) return;
                    if (currentPage < totalPages) window.epubproGoNextPage();
                    else finishAutoScrollChapter();
                }

                // Trang chia lại hoặc nội dung đã thay: cùng số trang nhưng chữ khác, phải đếm lại từ đầu.
                function resetAutoPageTurn() {
                    autoTurnPage = 0;
                }
                window.addEventListener('resize', resetAutoPageTurn, { passive: true });

                function scheduleAutoScroll() {
                    isAutoScrollScheduled = true;
                    if (window.epubproIsHorizontal) setTimeout(runAutoScroll, AUTO_TURN_TICK_MS);
                    else window.requestAnimationFrame(runAutoScroll);
                }

                function runAutoScroll() {
                    isAutoScrollScheduled = false;
                    if (autoScrollSpeed <= 0) return;
                    scheduleAutoScroll();
                    var now = performance.now();
                    var elapsedMs = now - autoScrollLastTick;
                    autoScrollLastTick = now;
                    // Trang vừa bị khựng thì không nhảy bù một đoạn dài.
                    if (window.epubproIsHorizontal) stepAutoPageTurn(Math.min(elapsedMs, AUTO_TURN_TICK_MS * 2));
                    else stepAutoScroll(now, Math.min(elapsedMs, 50));
                }

                // App gọi khi bật, tắt, tạm dừng hoặc đổi tốc độ. charactersPerMinute = 0 là dừng.
                window.epubproSetAutoScroll = function(charactersPerMinute) {
                    var isStarting = autoScrollSpeed <= 0 && charactersPerMinute > 0;
                    autoScrollSpeed = Math.max(0, Number(charactersPerMinute) || 0);
                    if (autoScrollSpeed === 0) isAutoScrollHeld = false;
                    if (!isStarting) return;
                    isAutoScrollChapterDone = false;
                    autoScrollLastTick = performance.now();
                    if (!isAutoScrollScheduled) scheduleAutoScroll();
                };

                // App báo ngón tay đang đặt trên trang. Trang không tự biết được lúc thả tay, vì WebView gửi
                // touchcancel ngay khi bắt đầu cuộn.
                window.epubproHoldAutoScroll = function(isHeld) {
                    isAutoScrollHeld = isHeld === true;
                };
"""
