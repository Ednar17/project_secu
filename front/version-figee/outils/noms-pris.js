// Les noms qu'une page et un formulaire ont déjà : un champ ou une image qui en prendrait un le cacherait (noyau/dom.js).
//
// Dans un navigateur, le noyau les lit sur place. Sous Node, le faux DOM n'en connaissait qu'une poignée : un nom comme « click »
// passait les essais, et se faisait refuser à l'écran. D'où ces listes, figées.
//
// Source : les interfaces Document et HTMLFormElement, avec ce dont elles héritent, dans le lib.dom.d.ts de TypeScript 6.0.3 (livré
// avec Visual Studio Code). 271 et 344 noms ; Chrome 156 en a 307 et 371. Il en manque donc : ce qui est refusé ici l'est
// en principe à l'écran, mais un nom accepté ici peut encore y être refusé. Le remède ne dépend d'aucune liste : un `id` ou un `name`
// fait avec une donnée porte un préfixe fixe et un tiret (« affiche-click »).

const COMMUNS = (
  'ATTRIBUTE_NODE CDATA_SECTION_NODE COMMENT_NODE DOCUMENT_FRAGMENT_NODE DOCUMENT_NODE DOCUMENT_POSITION_CONTAINED_BY '
  + 'DOCUMENT_POSITION_CONTAINS DOCUMENT_POSITION_DISCONNECTED DOCUMENT_POSITION_FOLLOWING '
  + 'DOCUMENT_POSITION_IMPLEMENTATION_SPECIFIC DOCUMENT_POSITION_PRECEDING DOCUMENT_TYPE_NODE ELEMENT_NODE ENTITY_NODE '
  + 'ENTITY_REFERENCE_NODE NOTATION_NODE PROCESSING_INSTRUCTION_NODE TEXT_NODE addEventListener append appendChild baseURI '
  + 'childElementCount childNodes children cloneNode compareDocumentPosition contains customElementRegistry dir '
  + 'dispatchEvent firstChild firstElementChild getAnimations getElementsByClassName getElementsByTagName '
  + 'getElementsByTagNameNS getRootNode hasChildNodes hidden insertBefore isConnected isDefaultNamespace isEqualNode '
  + 'isSameNode lastChild lastElementChild lookupNamespaceURI lookupPrefix moveBefore nextSibling nodeName nodeType '
  + 'nodeValue normalize onabort onanimationcancel onanimationend onanimationiteration onanimationstart onauxclick '
  + 'onbeforeinput onbeforematch onbeforetoggle onblur oncancel oncanplay oncanplaythrough onchange onclick onclose '
  + 'oncommand oncontextlost oncontextmenu oncontextrestored oncopy oncuechange oncut ondblclick ondrag ondragend '
  + 'ondragenter ondragleave ondragover ondragstart ondrop ondurationchange onemptied onended onerror onfocus onformdata '
  + 'onfullscreenchange onfullscreenerror ongotpointercapture oninput oninvalid onkeydown onkeypress onkeyup onload '
  + 'onloadeddata onloadedmetadata onloadstart onlostpointercapture onmousedown onmouseenter onmouseleave onmousemove '
  + 'onmouseout onmouseover onmouseup onpaste onpause onplay onplaying onpointercancel onpointerdown onpointerenter '
  + 'onpointerleave onpointermove onpointerout onpointerover onpointerrawupdate onpointerup onprogress onratechange onreset '
  + 'onresize onscroll onscrollend onsecuritypolicyviolation onseeked onseeking onselect onselectionchange onselectstart '
  + 'onslotchange onstalled onsubmit onsuspend ontimeupdate ontoggle ontouchcancel ontouchend ontouchmove ontouchstart '
  + 'ontransitioncancel ontransitionend ontransitionrun ontransitionstart onvolumechange onwaiting onwebkitanimationend '
  + 'onwebkitanimationiteration onwebkitanimationstart onwebkittransitionend onwheel ownerDocument parentElement parentNode '
  + 'prepend previousSibling querySelector querySelectorAll removeChild removeEventListener replaceChild replaceChildren '
  + 'textContent title'
).split(' ');

const DE_LA_PAGE = (
  'URL activeElement activeViewTransition adoptNode adoptedStyleSheets alinkColor all anchors applets bgColor body '
  + 'captureEvents caretPositionFromPoint caretRangeFromPoint characterSet charset clear close compatMode contentType '
  + 'cookie createAttribute createAttributeNS createCDATASection createComment createDocumentFragment createElement '
  + 'createElementNS createEvent createExpression createNSResolver createNodeIterator createProcessingInstruction '
  + 'createRange createTextNode createTreeWalker currentScript defaultView designMode doctype documentElement documentURI '
  + 'domain elementFromPoint elementsFromPoint embeds evaluate execCommand exitFullscreen exitPictureInPicture '
  + 'exitPointerLock fgColor fonts forms fragmentDirective fullscreen fullscreenElement fullscreenEnabled getElementById '
  + 'getElementsByName getSelection hasFocus hasStorageAccess head images implementation importNode inputEncoding '
  + 'lastModified linkColor links location onpointerlockchange onpointerlockerror onreadystatechange onvisibilitychange '
  + 'open pictureInPictureElement pictureInPictureEnabled plugins pointerLockElement queryCommandEnabled '
  + 'queryCommandIndeterm queryCommandState queryCommandSupported queryCommandValue readyState referrer releaseEvents '
  + 'requestStorageAccess rootElement scripts scrollingElement startViewTransition styleSheets timeline visibilityState '
  + 'vlinkColor write writeln'
).split(' ');

const D_UN_FORMULAIRE = (
  'acceptCharset accessKey accessKeyLabel action after animate ariaActiveDescendantElement ariaAtomic ariaAutoComplete '
  + 'ariaBrailleLabel ariaBrailleRoleDescription ariaBusy ariaChecked ariaColCount ariaColIndex ariaColIndexText '
  + 'ariaColSpan ariaControlsElements ariaCurrent ariaDescribedByElements ariaDescription ariaDetailsElements ariaDisabled '
  + 'ariaErrorMessageElements ariaExpanded ariaFlowToElements ariaHasPopup ariaHidden ariaInvalid ariaKeyShortcuts '
  + 'ariaLabel ariaLabelledByElements ariaLevel ariaLive ariaModal ariaMultiLine ariaMultiSelectable ariaOrientation '
  + 'ariaOwnsElements ariaPlaceholder ariaPosInSet ariaPressed ariaReadOnly ariaRelevant ariaRequired ariaRoleDescription '
  + 'ariaRowCount ariaRowIndex ariaRowIndexText ariaRowSpan ariaSelected ariaSetSize ariaSort ariaValueMax ariaValueMin '
  + 'ariaValueNow ariaValueText assignedSlot attachInternals attachShadow attributeStyleMap attributes autocapitalize '
  + 'autocomplete autocorrect autofocus before blur checkValidity checkVisibility classList className click clientHeight '
  + 'clientLeft clientTop clientWidth closest computedStyleMap contentEditable currentCSSZoom dataset draggable elements '
  + 'encoding enctype enterKeyHint focus getAttribute getAttributeNS getAttributeNames getAttributeNode getAttributeNodeNS '
  + 'getBoundingClientRect getClientRects getHTML hasAttribute hasAttributeNS hasAttributes hasPointerCapture hidePopover '
  + 'id inert innerHTML innerText inputMode insertAdjacentElement insertAdjacentHTML insertAdjacentText isContentEditable '
  + 'lang length localName matches method name namespaceURI nextElementSibling noValidate nonce offsetHeight offsetLeft '
  + 'offsetParent offsetTop offsetWidth outerHTML outerText part popover prefix previousElementSibling rel relList '
  + 'releasePointerCapture remove removeAttribute removeAttributeNS removeAttributeNode replaceWith reportValidity '
  + 'requestFullscreen requestPointerLock requestSubmit reset role scroll scrollBy scrollHeight scrollIntoView scrollLeft '
  + 'scrollTo scrollTop scrollWidth setAttribute setAttributeNS setAttributeNode setAttributeNodeNS setHTMLUnsafe '
  + 'setPointerCapture shadowRoot showPopover slot spellcheck style submit tabIndex tagName target toggleAttribute '
  + 'togglePopover translate webkitMatchesSelector writingSuggestions'
).split(' ');

export const NOMS_DU_DOCUMENT = new Set([...COMMUNS, ...DE_LA_PAGE]);
export const NOMS_DU_FORMULAIRE = new Set([...COMMUNS, ...D_UN_FORMULAIRE]);
