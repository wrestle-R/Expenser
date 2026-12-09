const IGNORED_CATEGORY = "[ignore]";

function isIgnoredCategory(category) {
  return category?.trim().toLowerCase() === IGNORED_CATEGORY;
}

module.exports = { IGNORED_CATEGORY, isIgnoredCategory };
