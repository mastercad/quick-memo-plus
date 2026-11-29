(function () {
    "use strict";

    var editor = RE.editor;
    var blockSelector = "address,article,aside,blockquote,dd,div,dl,dt,figcaption,"
        + "figure,h1,h2,h3,h4,h5,h6,li,ol,p,pre,section,table,td,th,ul";
    var doneSelector = "[data-memo-line-done]";
    var gesture = null;

    // A line follows the note's paragraph and line breaks. Soft wraps belong to the same line.
    function linesIn(container) {
        var lines = [[]];
        function breakLine() {
            if (lines[lines.length - 1].length) {
                lines.push([]);
            }
        }
        function visit(parent) {
            for (var node = parent.firstChild; node; node = node.nextSibling) {
                if (node.nodeType === Node.TEXT_NODE) {
                    if (node.length) {
                        lines[lines.length - 1].push(node);
                    }
                } else if (node.nodeType === Node.ELEMENT_NODE) {
                    if (node.matches("br,hr")) {
                        breakLine();
                    } else if (node.matches(blockSelector)) {
                        breakLine();
                        visit(node);
                        breakLine();
                    } else {
                        visit(node);
                    }
                }
            }
        }
        visit(container);
        return lines;
    }

    function lineAt(x, y) {
        var caret = document.caretPositionFromPoint
            ? document.caretPositionFromPoint(x, y) : document.caretRangeFromPoint(x, y);
        var anchor = caret && (caret.offsetNode || caret.startContainer);
        if (!anchor || !editor.contains(anchor)) {
            return null;
        }
        var element = anchor.nodeType === Node.TEXT_NODE ? anchor.parentElement : anchor;
        var block = element.closest(blockSelector);
        if (!block || !editor.contains(block)) {
            block = editor;
        }
        var range = document.createRange();
        var nearest = null;
        var bestDistance = Infinity;
        linesIn(block).forEach(function (nodes) {
            nodes.forEach(function (node) {
                range.selectNodeContents(node);
                Array.from(range.getClientRects()).forEach(function (rect) {
                    if (y < rect.top || y > rect.bottom || rect.width === 0) {
                        return;
                    }
                    var distance = Math.max(rect.left - x, x - rect.right, 0);
                    if (distance < bestDistance) {
                        nearest = nodes;
                        bestDistance = distance;
                    }
                });
            });
        });
        return nearest;
    }

    function setLineDone(nodes, done) {
        var selection = window.getSelection();
        var anchor = selection.anchorNode;
        var anchorOffset = selection.anchorOffset;
        var focus = selection.focusNode;
        var focusOffset = selection.focusOffset;
        var changed = false;

        nodes.forEach(function (node) {
            var marker = node.parentElement.closest(doneSelector);
            if (done && !marker) {
                marker = document.createElement("s");
                marker.setAttribute("data-memo-line-done", "");
                node.parentNode.insertBefore(marker, node);
                marker.appendChild(node);
                changed = true;
            } else if (!done && marker) {
                while (marker.firstChild) {
                    marker.parentNode.insertBefore(marker.firstChild, marker);
                }
                marker.parentNode.removeChild(marker);
                changed = true;
            }
        });
        if (changed) {
            if (anchor && focus && editor.contains(anchor) && editor.contains(focus)) {
                selection.setBaseAndExtent(anchor, Math.min(anchorOffset, boundaryLength(anchor)),
                    focus, Math.min(focusOffset, boundaryLength(focus)));
            }
            RE.callback();
        }
    }

    function boundaryLength(node) {
        return node.nodeType === Node.TEXT_NODE ? node.length : node.childNodes.length;
    }

    editor.addEventListener("touchstart", function (event) {
        var touch = event.touches[0];
        gesture = event.touches.length === 1 ? {x: touch.clientX, y: touch.clientY} : null;
    }, {passive: true});

    editor.addEventListener("touchmove", function (event) {
        if (!gesture) {
            return;
        }
        var dx = Math.abs(event.touches[0].clientX - gesture.x);
        var dy = Math.abs(event.touches[0].clientY - gesture.y);
        if (!gesture.horizontal && Math.max(dx, dy) >= 12) {
            if (dx <= dy * 1.5) {
                gesture = null;
                return;
            }
            gesture.horizontal = true;
        }
        if (gesture.horizontal && event.cancelable) {
            event.preventDefault();
        }
    }, {passive: false});

    editor.addEventListener("touchend", function (event) {
        var start = gesture;
        gesture = null;
        if (!start || !start.horizontal) {
            return;
        }
        var touch = event.changedTouches[0];
        var dx = touch.clientX - start.x;
        var dy = touch.clientY - start.y;
        if (Math.abs(dx) < 40 || Math.abs(dx) < Math.abs(dy) * 1.5) {
            return;
        }
        var nodes = lineAt(start.x, start.y);
        if (nodes) {
            event.preventDefault();
            var rtl = getComputedStyle(nodes[0].parentElement).direction === "rtl";
            setLineDone(nodes, rtl ? dx < 0 : dx > 0);
        }
    }, {passive: false});

    editor.addEventListener("touchcancel", function () {
        gesture = null;
    }, {passive: true});
}());
