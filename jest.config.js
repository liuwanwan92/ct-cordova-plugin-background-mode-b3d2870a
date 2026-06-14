module.exports = {
    testEnvironment: 'node',
    testMatch: ['<rootDir>/test/**/*.test.js'],
    clearMocks: true,
    restoreMocks: true,
    collectCoverageFrom: [
        'www/**/*.js',
        'src/browser/**/*.js'
    ],
    coverageDirectory: 'coverage',
    verbose: true
};
